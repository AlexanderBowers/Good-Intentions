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
    private val fabMarginPx by lazy { (24 * resources.displayMetrics.density).toInt() }
    private val fabClearancePx by lazy { (96 * resources.displayMetrics.density).toInt() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRoutineListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.root.setPadding(0, bars.top, 0, 0)
            // Keep the XML side/top padding; leave room at the bottom for the FAB
            binding.recyclerView.updatePadding(bottom = bars.bottom + fabClearancePx)
            binding.fabAddRoutine.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = fabMarginPx + bars.bottom
            }
            insets
        }

        adapter = RoutineAdapter(
            onToggle = { routine, isChecked ->
                lifecycleScope.launch {
                    configRepository.saveRoutine(routine.copy(isManuallyActive = isChecked))
                    // A manual routine without a place "starts" and "ends" when switched
                    val all = configRepository.routineListFlow.first()
                    val r = all.firstOrNull { it.id == routine.id } ?: return@launch
                    if (r in com.example.goodintentions.domain.RoutineTimeAutomation.candidates(all)) {
                        val ctx = applicationContext
                        if (isChecked && r.form?.showLastOnArrive == true)
                            com.example.goodintentions.context.PlaceVisitHandler.showLastNotes(ctx, r)
                        if (!isChecked && r.form?.askOnLeave == true)
                            com.example.goodintentions.context.PlaceVisitHandler.askForNotes(ctx, r)
                    }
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

        binding.fabAddRoutine.setOnClickListener {
            startActivity(
                Intent(this, EditRoutineActivity::class.java)
                    .putExtra(EditRoutineActivity.EXTRA_ROUTINE_ID, -1L)
            )
        }

        lifecycleScope.launch {
            configRepository.routinesFlow.flowWithLifecycle(lifecycle).collectLatest { routines ->
                adapter.placeLabels = configRepository.getPlaces().associate { it.id to it.label }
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

                if (routines.isEmpty()) {
                    binding.emptyText.visibility = View.VISIBLE
                    binding.recyclerView.visibility = View.GONE
                } else {
                    binding.emptyText.visibility = View.GONE
                    binding.recyclerView.visibility = View.VISIBLE
                }
            }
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
        b.tvEmoji.text       = routine.emoji
        b.tvRoutineName.text = routine.name
        b.tvScheduleSummary.text = routine.listSummary() +
            (routine.placeId?.let { placeLabels[it] }?.let { " · " + context.getString(R.string.edit_routine_where_at, it) } ?: "")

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

// ─── Extension: display summary on raw Routine ────────────────────────────────

private fun Routine.listSummary(): String {
    val scheduleStr = when (val s = schedule) {
        is RoutineSchedule.Manual     -> "Manual"
        is RoutineSchedule.DaysOfWeek -> formatDays(s.days)
        is RoutineSchedule.TimedDays  -> "${formatDays(s.days)} from ${fmtHour(s.activateHour)}"
        null                          -> "Inherits schedule"
    }
    val timeStr = if (startHour != null && endHour != null) {
        "${fmtHour(startHour)}–${fmtHour(endHour)}"
    } else "Inherits hours"

    val thresholdStr = if (alertThresholdMinutes != null) {
        "$alertThresholdMinutes min interval"
    } else "Inherits threshold"

    return "$scheduleStr · $timeStr · $thresholdStr"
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
    val amPm = if (h >= 12) "PM" else "AM"
    var hr12 = h % 12
    if (hr12 == 0) hr12 = 12
    return "$hr12 $amPm"
}