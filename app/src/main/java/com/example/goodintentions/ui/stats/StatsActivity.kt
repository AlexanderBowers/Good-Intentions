package com.example.goodintentions.ui.stats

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
import com.example.goodintentions.domain.TaskStats
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Calendar

class StatsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityStatsBinding
    private lateinit var database: AppDatabase
    private val configRepository get() = (application as GoodIntentionsApplication).configRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStatsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        database = AppDatabase.getDatabase(applicationContext)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.root.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }

        loadStats()
    }

    private fun loadStats() {
        lifecycleScope.launch {
            val weekStart   = weekStartMs()
            // Every check-in counts now: there is no "answer" to filter on
            val events      = database.activityEventDao().getAllEventsForWeek(weekStart).first()
            val completions = database.intentionCompletionDao().completedSince(weekStart).first()
            val openTasks   = configRepository.intentionListFlow.first()
            val countsById  = database.activityEventDao().checkInCountsByIntention().first()
                .associate { it.intentionId to it.count }

            if (events.isEmpty() && completions.isEmpty()) {
                binding.tvNoData.visibility = View.VISIBLE
                listOf(binding.layoutSummary, binding.cardAverage, binding.cardFinished,
                    binding.cardTopApp, binding.cardDailyBreakdown).forEach { it.visibility = View.GONE }
                showOpenTasks(openTasks.map { it.text to (countsById[it.id] ?: 0) })
                return@launch
            }
            binding.tvNoData.visibility = View.GONE

            binding.tvCheckinCount.text   = events.size.toString()
            binding.tvTasksDoneCount.text = completions.size.toString()

            // Headline: check-ins per finished task
            val average = TaskStats.averageCheckIns(completions.map { it.checkInCount })
            binding.tvAverage.text = average?.let { TaskStats.format(it) } ?: "—"
            binding.tvAverageDetail.text = if (average != null)
                resources.getQuantityString(R.plurals.stats_average_detail, completions.size, completions.size)
            else getString(R.string.stats_average_none)

            // Finished this week, most recent first
            binding.cardFinished.visibility = if (completions.isEmpty()) View.GONE else View.VISIBLE
            fillTaskRows(binding.layoutFinished, completions.take(10).map { it.text to it.checkInCount })

            showOpenTasks(openTasks.map { it.text to (countsById[it.id] ?: 0) })

            // Top check-in app
            val topApp = events.groupingBy { it.appPackage }.eachCount().maxByOrNull { it.value }
            if (topApp != null && topApp.key.isNotBlank()) {
                binding.cardTopApp.visibility = View.VISIBLE
                binding.tvTopApp.text = runCatching {
                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(topApp.key, 0)).toString()
                }.getOrElse { topApp.key.substringAfterLast(".").replaceFirstChar { it.uppercaseChar() } }
                binding.tvTopAppDetail.text =
                    resources.getQuantityString(R.plurals.stats_top_app_detail, topApp.value, topApp.value)
            } else binding.cardTopApp.visibility = View.GONE

            if (events.isNotEmpty()) buildDayBars(events) else binding.cardDailyBreakdown.visibility = View.GONE
        }
    }

    private fun showOpenTasks(rows: List<Pair<String, Int>>) {
        binding.cardOpenTasks.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        fillTaskRows(binding.layoutOpenTasks, rows)
    }

    /** One row per task: its text and a "N check-ins" pill. */
    private fun fillTaskRows(container: LinearLayout, rows: List<Pair<String, Int>>) {
        container.removeAllViews()
        rows.forEach { (text, count) ->
            val row = layoutInflater.inflate(R.layout.item_task_stat, container, false)
            row.findViewById<TextView>(R.id.tvTaskText).text = text
            row.findViewById<TextView>(R.id.tvTaskCount).text =
                resources.getQuantityString(R.plurals.stats_task_checkins, count, count)
            container.addView(row)
        }
    }

    /**
     * Builds a simple 7-column bar chart — one column per day of the week
     * (Sun–Sat), scaled to the tallest day. Today's column is highlighted.
     */
    private fun buildDayBars(events: List<ActivityEvent>) {
        val labels = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        val counts = IntArray(7)
        events.forEach { event ->
            val dow = Calendar.getInstance()
                .apply { timeInMillis = event.timestamp }
                .get(Calendar.DAY_OF_WEEK) - 1   // 0=Sun … 6=Sat
            counts[dow]++
        }

        val maxCount    = counts.max().coerceAtLeast(1)
        val maxBarPx    = resources.getDimensionPixelSize(R.dimen.fab_bottom_clearance)  // 88dp
        val minBarPx    = 8
        val today       = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1

        val container = binding.layoutDayBars
        container.removeAllViews()

        for (i in 0..6) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity     = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
                setPadding(4, 0, 4, 0)
            }

            // Count above bar
            val countTv = TextView(this).apply {
                text      = if (counts[i] > 0) counts[i].toString() else ""
                textSize  = 10f
                gravity   = Gravity.CENTER
                setTextColor(getColor(R.color.on_surface_variant))
            }

            // Bar
            val barH = if (counts[i] == 0) minBarPx
                       else (maxBarPx * counts[i] / maxCount).coerceAtLeast(minBarPx)
            val colorRes = if (i == today) R.color.primary else R.color.primary_container
            val bar = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, barH
                ).apply { topMargin = 4 }
                background = GradientDrawable().apply {
                    setColor(getColor(colorRes))
                    cornerRadius = 8f
                }
            }

            // Day label below bar
            val dayTv = TextView(this).apply {
                text      = labels[i]
                textSize  = 10f
                gravity   = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 4 }
                setTextColor(
                    if (i == today) getColor(R.color.primary)
                    else getColor(R.color.on_surface_variant)
                )
            }

            col.addView(countTv)
            col.addView(bar)
            col.addView(dayTv)
            container.addView(col)
        }

        binding.cardDailyBreakdown.visibility = View.VISIBLE
    }

    /** Returns the timestamp for the start of the current Sunday (00:00:00). */
    private fun weekStartMs(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        set(Calendar.DAY_OF_WEEK, Calendar.SUNDAY)
    }.timeInMillis

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }
}
