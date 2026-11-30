package com.example.goodintentions.ui.routines

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.goodintentions.R
import com.example.goodintentions.ui.theme.themeColor
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.config.Routine
import com.example.goodintentions.config.RoutineSchedule
import com.example.goodintentions.databinding.ActivityRoutineListBinding
import com.example.goodintentions.databinding.ItemRoutineBinding
import com.example.goodintentions.domain.ActiveRoutineSelector
import com.example.goodintentions.domain.RoutineError
import com.example.goodintentions.domain.RoutineResolver
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class RoutineListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRoutineListBinding
    private val configRepository get() = (application as GoodIntentionsApplication).configRepository
    private lateinit var adapter: RoutineAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRoutineListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.example.goodintentions.ui.nav.BottomNav.attach(this, binding.navBar.bottomNav, R.id.nav_routines)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            binding.root.setPadding(bars.left, bars.top, bars.right, 0)
            insets
        }

        adapter = RoutineAdapter(
            onToggle = { routine, isChecked ->
                lifecycleScope.launch {
                    configRepository.saveRoutine(routine.copy(isManuallyActive = isChecked))
                    // Switching a manual routine starts or ends it (notes automations)
                    com.example.goodintentions.context.PlaceVisitHandler.onManualToggle(applicationContext, routine.id, isChecked)
                }
            },
            onEdit = { routine ->
                startActivity(
                    Intent(this, EditRoutineActivity::class.java)
                        .putExtra(EditRoutineActivity.EXTRA_ROUTINE_ID, routine.id)
                )
            },
            onDelete = { routine ->
                confirmDelete(routine)
            },
            onNotes = { routine ->
                startActivity(com.example.goodintentions.ui.notes.NotesActivity.viewIntent(this, routine.id))
            }
        )

        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = adapter
        com.example.goodintentions.utils.LocationState.watch(this, this) {
            lifecycleScope.launch {
                showResolver(lastActiveCount, configRepository.getActiveResolvedRoutine(), configRepository.getPlaces())
            }
        }

        binding.fabAddRoutine.setOnClickListener {
            startActivity(
                Intent(this, EditRoutineActivity::class.java)
                    .putExtra(EditRoutineActivity.EXTRA_ROUTINE_ID, -1L)
            )
        }

        lifecycleScope.launch {
            configRepository.routinesFlow.flowWithLifecycle(lifecycle).collectLatest { routines ->
                val places = configRepository.getPlaces()
                adapter.placeLabels = places.associate { it.id to it.label }
                // Same rule the tracking service uses: today's schedule AND inside active hours
                val now = java.util.Calendar.getInstance()
                val activeRoutines = ActiveRoutineSelector.activeRoutines(
                    routines,
                    now.get(java.util.Calendar.DAY_OF_WEEK),
                    now.get(java.util.Calendar.HOUR_OF_DAY),
                    configRepository.getPlacesInside()
                )
                val errors = RoutineResolver.validate(routines)

                val activeIds = activeRoutines.map { it.id }.toSet()
                val brokenIds = errors.mapNotNull { error ->
                    when (error) {
                        is RoutineError.MissingParent -> routines.firstOrNull { it.name == error.routineName }?.id
                        is RoutineError.IncompleteRoot -> routines.firstOrNull { it.name == error.routineName }?.id
                        else -> null
                    }
                }.toSet()

                adapter.submitRoutines(routines, activeIds, brokenIds)
                lastActiveCount = activeRoutines.size
                showResolver(activeRoutines.size, configRepository.getActiveResolvedRoutine(), places)

                binding.emptyText.visibility = if (routines.isEmpty()) View.VISIBLE else View.GONE
                binding.recyclerView.visibility = if (routines.isEmpty()) View.GONE else View.VISIBLE
            }
        }
    }

    /** Active routines at the last refresh, to redraw "Running now" when location changes. */
    private var lastActiveCount = 0

    /** "Running now": the routine in charge (after merging overlaps) and how merging works. */
    private suspend fun showResolver(
        activeCount: Int,
        enforced: com.example.goodintentions.domain.ResolvedRoutine?,
        places: List<com.example.goodintentions.config.Place>
    ) {
        binding.tvResolverCount.text = resources.getQuantityString(R.plurals.routines_enabled_count, activeCount, activeCount)
        if (enforced == null) {
            val waiting = configRepository.getRoutinesWaitingForPlace().firstOrNull()
            val waitPlace = waiting?.placeId?.let { id -> places.firstOrNull { it.id == id }?.label }
            val locationOff = !com.example.goodintentions.utils.LocationState.isOn(this)
            binding.tvResolverTitle.text = when {
                waiting != null && waitPlace != null && locationOff ->
                    getString(R.string.routines_resolver_location_off, "${waiting.emoji} ${waiting.name}", waitPlace)
                waiting != null && waitPlace != null ->
                    getString(R.string.routines_resolver_waiting, "${waiting.emoji} ${waiting.name}", waitPlace)
                else -> getString(R.string.routines_resolver_none)
            }
            binding.tvResolverDetail.text = if (waiting != null && waitPlace != null && locationOff)
                getString(R.string.routines_resolver_location_off_detail)
            else getString(R.string.routines_resolver_detail)
            return
        }
        val name = "${enforced.emoji} ${enforced.name}"
        val place = enforced.placeId?.let { id -> places.firstOrNull { it.id == id }?.label }
        binding.tvResolverTitle.text = if (place != null)
            getString(R.string.routines_resolver_active_at, name, enforced.alertThresholdMinutes, place)
        else getString(R.string.routines_resolver_active, name, enforced.alertThresholdMinutes)
        binding.tvResolverDetail.text = if (activeCount > 1)
            getString(R.string.routines_resolver_merged, activeCount.toString())
        else getString(R.string.routines_resolver_detail)
        if (place != null && !com.example.goodintentions.utils.LocationState.isOn(this)) {
            binding.tvResolverDetail.text = getString(R.string.location_off_leaving, place)
        }
    }

    private fun confirmDelete(routine: Routine) {
        val title = getString(R.string.routines_delete_confirm, routine.name)
        val message = getString(R.string.routines_delete_confirm_detail)

        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(R.string.routines_delete_yes) { _, _ ->
                lifecycleScope.launch {
                    configRepository.deleteRoutine(routine)
                    if (routine.iconImage != null) {
                        RoutineIcons.deleteUnused(applicationContext, configRepository.routineListFlow.first())
                    }
                    Snackbar.make(binding.root, "${routine.name} deleted", Snackbar.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}

// ─── Adapter ─────────────────────────────────────────────────────────────

class RoutineAdapter(
    private val onToggle: (Routine, Boolean) -> Unit,
    private val onEdit:   (Routine) -> Unit,
    private val onDelete: (Routine) -> Unit,
    private val onNotes:  (Routine) -> Unit
) : RecyclerView.Adapter<RoutineAdapter.RoutineViewHolder>() {

    private var routines  = listOf<Routine>()
    private var activeIds = setOf<Long>()
    private var brokenIds = setOf<Long>()

    fun submitRoutines(
        newRoutines:  List<Routine>,
        newActiveIds: Set<Long>,
        newBrokenIds: Set<Long>
    ) {
        val diffCallback = RoutineDiffCallback(routines, newRoutines, activeIds, newActiveIds, brokenIds, newBrokenIds)
        val diffResult = DiffUtil.calculateDiff(diffCallback)

        routines  = newRoutines
        activeIds = newActiveIds
        brokenIds = newBrokenIds

        diffResult.dispatchUpdatesTo(this)
    }

    /** Place id → "🏠 Home", for "· at 🏠 Home" in each row. */
    var placeLabels: Map<Long, String> = emptyMap()

    class RoutineViewHolder(val binding: ItemRoutineBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RoutineViewHolder {
        val b = ItemRoutineBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return RoutineViewHolder(b)
    }

    override fun onBindViewHolder(holder: RoutineViewHolder, position: Int) {
        val routine = routines[position]
        val b = holder.binding
        val context = holder.itemView.context

        // ── Identity ──────────────────────────────────────────────────────
        RoutineIcons.bind(b.tvEmoji, b.ivIcon, routine)
        b.tvRoutineName.text = routine.name
        // Let the native switch announce its checked state after the routine's
        // name, rather than describing every switch as an "Enable" action.
        b.switchActive.contentDescription = context.getString(R.string.ui_named_routine_switch, routine.name)
        val resolved = RoutineResolver.resolve(routine, routines)
        b.tvScheduleSummary.text = routine.metaLine(resolved, placeLabels)
        bindDays(b.layoutDays, (resolved?.schedule ?: routine.schedule))

        // ── Active now chip ───────────────────────────────────────────────
        b.chipActive.visibility =
            if (routine.id in activeIds) View.VISIBLE else View.GONE

        // ── Inherits from chip ────────────────────────────────────────────
        val parentName = routines.firstOrNull { it.id == routine.parentId }?.name
        if (parentName != null) {
            b.chipInherits.text       = context.getString(R.string.routines_inherited_from, parentName)
            b.chipInherits.visibility = View.VISIBLE
        } else {
            b.chipInherits.visibility = View.GONE
        }

        // ── Error chip ────────────────────────────────────────────────────
        b.chipError.visibility =
            if (routine.id in brokenIds) View.VISIBLE else View.GONE

        // ── Toggle vs Auto label ──────────────────────────────────────────
        when (routine.schedule) {
            is RoutineSchedule.Manual -> {
                b.switchActive.visibility = View.VISIBLE
                b.tvAutoLabel.visibility  = View.GONE
                b.switchActive.setOnCheckedChangeListener(null)
                b.switchActive.isChecked  = routine.isManuallyActive
                b.switchActive.setOnCheckedChangeListener { _, isChecked ->
                    onToggle(routine, isChecked)
                }
            }
            else -> {
                b.switchActive.visibility = View.GONE
                b.tvAutoLabel.visibility  = View.VISIBLE
            }
        }

        b.btnEdit.setOnClickListener   { onEdit(routine) }
        b.btnDelete.setOnClickListener { onDelete(routine) }
        b.btnNotes.visibility = if (routine.hasForm) View.VISIBLE else View.GONE
        b.btnNotes.setOnClickListener  { onNotes(routine) }
    }

    override fun getItemCount() = routines.size

    /** S M T W T F S dots; filled on the days the routine runs (none for manual routines). */
    private fun bindDays(container: android.widget.LinearLayout, schedule: RoutineSchedule?) {
        val ctx = container.context
        val days = when (schedule) {
            is RoutineSchedule.DaysOfWeek -> schedule.days
            is RoutineSchedule.TimedDays  -> schedule.days
            else -> emptySet()
        }
        container.visibility = if (schedule is RoutineSchedule.Manual || schedule == null) View.INVISIBLE else View.VISIBLE
        container.removeAllViews()
        val size = (28 * ctx.resources.displayMetrics.density).toInt()
        val gap = (3 * ctx.resources.displayMetrics.density).toInt()
        listOf("S", "M", "T", "W", "T", "F", "S").forEachIndexed { i, label ->
            val on = (i + 1) in days
            container.addView(android.widget.TextView(ctx).apply {
                text = label
                textSize = 14f
                minHeight = size
                gravity = android.view.Gravity.CENTER
                setTypeface(typeface, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                setBackgroundResource(if (on) R.drawable.bg_day_dot_on else R.drawable.bg_day_dot_off)
                setTextColor(ctx.themeColor(
                    if (on) com.google.android.material.R.attr.colorOnPrimaryContainer
                    else com.google.android.material.R.attr.colorOnSurfaceVariant))
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    size, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = if (i < 6) gap else 0 }
            })
        }
    }
}

// ─── DiffUtil for fine-grained UI updates ──────────────────────────────────

class RoutineDiffCallback(
    private val oldList: List<Routine>,
    private val newList: List<Routine>,
    private val oldActive: Set<Long>,
    private val newActive: Set<Long>,
    private val oldBroken: Set<Long>,
    private val newBroken: Set<Long>
) : DiffUtil.Callback() {

    override fun getOldListSize() = oldList.size
    override fun getNewListSize() = newList.size

    override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
        return oldList[oldItemPosition].id == newList[newItemPosition].id
    }

    override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
        val oldItem = oldList[oldItemPosition]
        val newItem = newList[newItemPosition]
        val id = oldItem.id

        return oldItem == newItem &&
                (id in oldActive == id in newActive) &&
                (id in oldBroken == id in newBroken)
    }
}

// ─── Extension: one-line summary for the card ────────────────────────────────

/** "⏱ Every 5m · 8 AM–6 PM · 🏠 Home" (effective values, inherited ones included). */
private fun Routine.metaLine(resolved: com.example.goodintentions.domain.ResolvedRoutine?, placeLabels: Map<Long, String>): String {
    val parts = mutableListOf<String>()
    val threshold = resolved?.alertThresholdMinutes ?: alertThresholdMinutes
    if (threshold != null) parts += "⏱ Every ${threshold}m"
    val start = resolved?.startHour ?: startHour
    val end = resolved?.endHour ?: endHour
    val sched = resolved?.schedule ?: schedule
    if (start != null && end != null) parts += when {
        com.example.goodintentions.config.RoutineTime.isAnyTime(start, end, sched) -> "Any time"
        com.example.goodintentions.config.RoutineTime.isAllDay(start, end) -> "All day"
        else -> "${fmtHour(start)}–${fmtHour(end)}"
    }
    when (val s = sched) {
        is RoutineSchedule.Manual -> parts += "Manual"
        is RoutineSchedule.TimedDays -> parts += "starts ${fmtHour(s.activateHour)}"
        else -> Unit
    }
    (resolved?.placeId ?: placeId)?.let { placeLabels[it] }?.let { parts += it }
    return parts.joinToString(" · ")
}

private fun formatDays(days: Set<Int>): String = when (days.sorted().toSet()) {
    setOf(2, 3, 4, 5, 6)       -> "Mon–Fri"
    setOf(1, 7)                 -> "Weekends"
    setOf(1, 2, 3, 4, 5, 6, 7) -> "Every day"
    else -> days.joinToString(", ") {
        when(it) {
            1 -> "Sun"
            2 -> "Mon"
            3 -> "Tue"
            4 -> "Wed"
            5 -> "Thu"
            6 -> "Fri"
            7 -> "Sat"
            else -> ""
        }
    }
}

private fun fmtHour(h: Int): String {
    val amPm = if (h % 24 >= 12) "PM" else "AM"
    var hr12 = (h % 24) % 12
    if (hr12 == 0) hr12 = 12
    return "$hr12 $amPm"
}
