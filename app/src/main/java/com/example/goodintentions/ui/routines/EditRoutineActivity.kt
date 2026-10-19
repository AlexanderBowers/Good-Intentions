package com.example.goodintentions.ui.routines

import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.config.ConfigRepository
import com.example.goodintentions.config.ExcludedAppOverrides
import com.example.goodintentions.config.Routine
import com.example.goodintentions.config.RoutineSchedule
import com.example.goodintentions.databinding.ActivityEditRoutineBinding
import com.example.goodintentions.ui.excluded.ExcludedAppsActivity
import com.google.android.material.chip.Chip
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import com.example.goodintentions.utils.applySystemBarPadding

class EditRoutineActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ROUTINE_ID        = "routine_id"

        fun intentForNew(context: Context) =
            Intent(context, EditRoutineActivity::class.java)

        fun intentForEdit(context: Context, routineId: Long) =
            Intent(context, EditRoutineActivity::class.java)
                .putExtra(EXTRA_ROUTINE_ID, routineId)
    }

    private lateinit var binding: ActivityEditRoutineBinding
    private lateinit var configRepository: ConfigRepository

    private var existingId: Long? = null
    private var existingRoutine: Routine? = null

    // Values shown when the screen opened — used to tell whether the user changed
    // a field a child routine was inheriting (null), so inheritance is preserved.
    private var loadedStartHour = 8
    private var loadedEndHour   = 22
    private var loadedThreshold = 5
    private var loadedDays: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7)
    private var startHour: Int = 8
    private var endHour:   Int = 22
    private var selectedEmoji: String = "🧠"
    private var selectedDays: MutableSet<Int> = mutableSetOf(1, 2, 3, 4, 5, 6, 7)

    // Where it runs: null = anywhere (or the parent's place for a child routine)
    private var placeId: Long? = null
    private var places: List<com.example.goodintentions.config.Place> = emptyList()

    // Apps that get a check-in the moment they open (this routine's own additions)
    private var onOpenPackages: Set<String> = emptySet()
    private var loadedOnOpenPackages: Set<String> = emptySet()

    // Notes form, edited in FormBuilderActivity and saved with the routine
    private var form: com.example.goodintentions.config.RoutineForm? = null

    private val editForm = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val (returned, newForm) = com.example.goodintentions.ui.notes.FormBuilderActivity.parseResult(result.data)
            if (returned) { form = newForm; updateFormSummary() }
        }
    }

    private val pickOnOpenApps = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            onOpenPackages = result.data
                ?.getStringArrayListExtra(ExcludedAppsActivity.EXTRA_SELECTED)
                ?.toSet() ?: emptySet()
            updateOnOpenSummary()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEditRoutineBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        configRepository = (application as GoodIntentionsApplication).configRepository

        existingId = intent.getLongExtra(EXTRA_ROUTINE_ID, -1L).takeIf { it != -1L }

        if (existingId != null) {
            supportActionBar?.title = getString(R.string.edit_routine_title_edit)
            loadExistingRoutine(existingId!!)
        } else {
            supportActionBar?.title = getString(R.string.edit_routine_title_new)
            setupEmojiChips(null)
            setupDayChips(selectedDays)
            updateTimeButtonLabels()
            setupThresholdSlider(5)
        }

        setupTimePickers()
        setupPlacePicker()
        setupOnOpenApps()
        setupNotes()
        setupSaveButton()
    }

    private fun loadExistingRoutine(id: Long) {
        lifecycleScope.launch {
            val routine = configRepository.routineListFlow.first().firstOrNull { it.id == id }
            if (routine == null) { finish(); return@launch }
            existingRoutine = routine

            binding.etName.setText(routine.name)
            selectedEmoji = routine.emoji
            startHour     = routine.startHour ?: 8
            endHour       = routine.endHour   ?: 22

            selectedDays = ((routine.schedule as? RoutineSchedule.DaysOfWeek)?.days
                ?: (routine.schedule as? RoutineSchedule.TimedDays)?.days
                ?: setOf(1,2,3,4,5,6,7)).toMutableSet()

            loadedStartHour = startHour
            loadedEndHour   = endHour
            loadedThreshold = routine.alertThresholdMinutes ?: 5
            loadedDays      = selectedDays.toSet()

            placeId = routine.placeId
            updatePlaceLabel()

            form = routine.form
            updateFormSummary()

            onOpenPackages       = routine.onOpenPromptOverrides?.add ?: emptySet()
            loadedOnOpenPackages = onOpenPackages
            updateOnOpenSummary()

            setupEmojiChips(selectedEmoji)
            setupDayChips(selectedDays)
            updateTimeButtonLabels()
            setupThresholdSlider(routine.alertThresholdMinutes ?: 5)
        }
    }

    private fun setupEmojiChips(current: String?) {
        val emojis = listOf("🧠","💼","📅","🌙","🏋️","🌅","📚","🎮","🍕","🎵","🏠","✈️")
        binding.chipGroupEmoji.removeAllViews()
        emojis.forEach { emoji ->
            val chip = Chip(this).apply {
                text        = emoji
                isCheckable = true
                isChecked   = emoji == (current ?: "🧠")
            }
            chip.setOnCheckedChangeListener { _, isChecked -> if (isChecked) selectedEmoji = emoji }
            binding.chipGroupEmoji.addView(chip)
        }
    }

    private fun setupDayChips(activeDays: Set<Int>) {
        val labels = mapOf(1 to "Su", 2 to "Mo", 3 to "Tu", 4 to "We", 5 to "Th", 6 to "Fr", 7 to "Sa")
        binding.chipGroupSchedule.removeAllViews()
        labels.forEach { (day, label) ->
            val chip = Chip(this).apply {
                text        = label
                isCheckable = true
                isChecked   = day in activeDays
            }
            chip.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) selectedDays.add(day) else selectedDays.remove(day)
            }
            binding.chipGroupSchedule.addView(chip)
        }
    }

    private fun setupTimePickers() {
        binding.btnStartTime.setOnClickListener {
            TimePickerDialog(this, { _, hour, _ ->
                startHour = hour
                updateTimeButtonLabels()
            }, startHour, 0, false).show()
        }
        binding.btnEndTime.setOnClickListener {
            TimePickerDialog(this, { _, hour, _ ->
                endHour = hour
                updateTimeButtonLabels()
            }, endHour, 0, false).show()
        }
    }

    private fun updateTimeButtonLabels() {
        binding.btnStartTime.text = formatHour(startHour)
        binding.btnEndTime.text   = formatHour(endHour)
    }

    private fun formatHour(hour: Int): String {
        val amPm = if (hour < 12) "AM" else "PM"
        val h = when { hour == 0 -> 12; hour <= 12 -> hour; else -> hour - 12 }
        return String.format(Locale.getDefault(), "%d:00 %s", h, amPm)
    }

    // ─── Where ────────────────────────────────────────────────────────────────

    private fun setupPlacePicker() {
        lifecycleScope.launch {
            places = configRepository.getPlaces()
            configRepositoryRoutines = configRepository.routineListFlow.first()
            updatePlaceLabel()
        }
        binding.btnChoosePlace.setOnClickListener { showPlaceChoices() }
    }

    private val isChildRoutine get() = existingRoutine?.parentId != null

    /** Anywhere (or "same as parent"), each saved place, or save where you are now. */
    private fun showPlaceChoices() {
        val anywhere = getString(if (isChildRoutine) R.string.edit_routine_where_parent else R.string.edit_routine_where_anywhere)
        val labels = listOf(anywhere) + places.map { it.label } + getString(R.string.edit_routine_where_add)
        val checked = places.indexOfFirst { it.id == placeId }.let { if (it < 0) 0 else it + 1 }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_routine_where_label)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                dialog.dismiss()
                when (which) {
                    0 -> { placeId = null; updatePlaceLabel() }
                    labels.lastIndex -> com.example.goodintentions.ui.places.PlaceDialogs.addPlaceHere(this) { place ->
                        places = places + place; placeId = place.id; updatePlaceLabel()
                    }
                    else -> { placeId = places[which - 1].id; updatePlaceLabel() }
                }
            }
            .show()
    }

    private fun updatePlaceLabel() {
        binding.btnChoosePlace.text = places.firstOrNull { it.id == placeId }
            ?.let { getString(R.string.edit_routine_where_at, it.label) }
            ?: getString(if (isChildRoutine) R.string.edit_routine_where_parent else R.string.edit_routine_where_anywhere)
        updateFormSummary()
    }

    // ─── Notes ────────────────────────────────────────────────────────────────

    private fun setupNotes() {
        updateFormSummary()
        binding.btnEditForm.setOnClickListener {
            val title = binding.etName.text?.toString()?.trim().orEmpty()
                .ifEmpty { getString(R.string.edit_routine_title_new) }
            editForm.launch(
                com.example.goodintentions.ui.notes.FormBuilderActivity.intent(this, form, title, hasPlace = effectivePlaceId() != null)
            )
        }
        binding.btnViewNotes.setOnClickListener {
            existingId?.let { startActivity(com.example.goodintentions.ui.notes.NotesActivity.viewIntent(this, it)) }
        }
    }

    /** This routine's place, or for a child routine left on "same as parent", the parent's. */
    private fun effectivePlaceId(): Long? = placeId ?: run {
        val all = configRepositoryRoutines
        var parent = all.firstOrNull { it.id == existingRoutine?.parentId }
        var guard = 0
        while (parent != null && parent.placeId == null && guard++ < 10) parent = all.firstOrNull { it.id == parent!!.parentId }
        parent?.placeId
    }
    private var configRepositoryRoutines: List<Routine> = emptyList()

    private fun updateFormSummary() {
        val f = form
        if (f == null || f.isEmpty) {
            binding.tvFormSummary.setText(R.string.edit_routine_notes_none)
            binding.btnEditForm.setText(R.string.edit_routine_notes_set_up)
            binding.btnViewNotes.visibility = android.view.View.GONE
            return
        }
        val parts = mutableListOf(f.fields.joinToString(", ") { it.label })
        val automations = buildList {
            val atPlace = effectivePlaceId() != null
            if (f.showLastOnArrive) add(getString(if (atPlace) R.string.edit_routine_notes_on_arrive else R.string.edit_routine_notes_on_start))
            if (f.askOnLeave) add(getString(if (atPlace) R.string.edit_routine_notes_on_leave else R.string.edit_routine_notes_on_end))
        }
        if (automations.isNotEmpty()) parts += automations.joinToString(" · ")
        binding.tvFormSummary.text = parts.joinToString("\n")
        binding.btnEditForm.setText(R.string.edit_routine_notes_edit)
        binding.btnViewNotes.visibility = if (existingId != null && existingRoutine?.form?.isEmpty == false) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun setupOnOpenApps() {
        updateOnOpenSummary()
        binding.btnChooseOnOpenApps.setOnClickListener {
            pickOnOpenApps.launch(
                ExcludedAppsActivity.pickIntent(
                    this, getString(R.string.edit_routine_on_open_picker_title), onOpenPackages
                )
            )
        }
    }

    private fun updateOnOpenSummary() {
        binding.tvOnOpenApps.text = if (onOpenPackages.isEmpty()) {
            getString(R.string.edit_routine_on_open_none)
        } else {
            onOpenPackages.map { pkg ->
                runCatching {
                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
                }.getOrElse { pkg }
            }.sorted().joinToString(", ")
        }
    }

    /** Keeps the stored delta untouched unless the user changed the selection. */
    private fun editedOnOpenOverrides(stored: ExcludedAppOverrides?): ExcludedAppOverrides? {
        if (onOpenPackages == loadedOnOpenPackages) return stored
        return ExcludedAppOverrides(add = onOpenPackages, remove = stored?.remove ?: emptySet())
            .takeUnless { it.isEmpty }
    }

    private fun setupThresholdSlider(initial: Int) {
        binding.sliderThreshold.value = initial.toFloat().coerceIn(1f, 60f)
        updateThresholdLabel(initial)
        binding.sliderThreshold.addOnChangeListener { _, value, _ -> updateThresholdLabel(value.toInt()) }
    }

    private fun updateThresholdLabel(minutes: Int) {
        binding.tvThresholdValue.text = resources.getQuantityString(R.plurals.threshold_minutes, minutes, minutes)
    }

    private fun setupSaveButton() {
        binding.btnSave.setOnClickListener {
            val name = binding.etName.text?.toString()?.trim()
            if (name.isNullOrEmpty()) { binding.tilName.error = getString(R.string.edit_routine_name_required); return@setOnClickListener }
            binding.tilName.error = null
            if (selectedDays.isEmpty()) { Toast.makeText(this, "Pick at least one day", Toast.LENGTH_SHORT).show(); return@setOnClickListener }

            // ── KEY FIX: reuse existingId when editing; only mint new ID for new routines ──
            val routineId = existingId ?: System.currentTimeMillis()

            val threshold = binding.sliderThreshold.value.toInt()
            val existing  = existingRoutine

            // Editing: copy the stored routine so parentId, app overrides, location and the
            // manual-active toggle survive. Fields a child was inheriting stay null unless changed.
            val routine = if (existing != null) {
                existing.copy(
                    name                  = name,
                    emoji                 = selectedEmoji,
                    startHour             = keepInherited(existing.startHour, loadedStartHour, startHour),
                    endHour               = keepInherited(existing.endHour, loadedEndHour, endHour),
                    alertThresholdMinutes = keepInherited(existing.alertThresholdMinutes, loadedThreshold, threshold),
                    schedule              = editedSchedule(existing.schedule),
                    onOpenPromptOverrides = editedOnOpenOverrides(existing.onOpenPromptOverrides),
                    placeId               = placeId,
                    form                  = form
                )
            } else {
                Routine(
                    id                    = routineId,
                    name                  = name,
                    emoji                 = selectedEmoji,
                    parentId              = null,
                    startHour             = startHour,
                    endHour               = endHour,
                    alertThresholdMinutes = threshold,
                    schedule              = RoutineSchedule.DaysOfWeek(selectedDays.toSet()),
                    excludedAppOverrides  = null,
                    onOpenPromptOverrides = editedOnOpenOverrides(null),
                    isManuallyActive      = false,
                    placeId               = placeId,
                    form                  = form
                )
            }

            lifecycleScope.launch {
                configRepository.saveRoutine(routine)
                Toast.makeText(this@EditRoutineActivity,
                    if (existingId != null) "Routine updated" else "Routine created",
                    Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    /**
     * Days unchanged → keep the stored schedule as-is (inherited null, Manual or TimedDays).
     * Days changed → TimedDays keeps its activation hour; anything else becomes DaysOfWeek.
     */
    private fun editedSchedule(stored: RoutineSchedule?): RoutineSchedule? = when {
        selectedDays == loadedDays            -> stored
        stored is RoutineSchedule.TimedDays   -> stored.copy(days = selectedDays.toSet())
        else                                  -> RoutineSchedule.DaysOfWeek(selectedDays.toSet())
    }

    /** null (inherit) stays null when the user left the value as it was shown. */
    private fun <T> keepInherited(stored: T?, shown: T, current: T): T? =
        if (stored == null && current == shown) null else current

    override fun onSupportNavigateUp(): Boolean { onBackPressedDispatcher.onBackPressed(); return true }
}