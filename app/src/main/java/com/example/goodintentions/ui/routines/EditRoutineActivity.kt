package com.example.goodintentions.ui.routines

import com.example.goodintentions.ui.theme.themeColor

import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.config.ConfigRepository
import com.example.goodintentions.config.ExcludedAppOverrides
import com.example.goodintentions.config.Place
import com.example.goodintentions.config.Routine
import com.example.goodintentions.config.RoutineForm
import com.example.goodintentions.config.RoutineSchedule
import com.example.goodintentions.databinding.ActivityEditRoutineBinding
import com.example.goodintentions.databinding.DialogAddIntentionBinding
import com.example.goodintentions.databinding.ViewSectionHeaderBinding
import com.example.goodintentions.ui.excluded.ExcludedAppsActivity
import com.example.goodintentions.ui.notes.FormBuilderActivity
import com.example.goodintentions.ui.notes.NotesActivity
import com.example.goodintentions.ui.places.PlaceDialogs
import com.example.goodintentions.ui.places.PlaceMapActivity
import com.example.goodintentions.utils.applySystemBarPadding
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Edit routine. Each section shows a one-line helper; its "?" opens the longer
 * explanation. The icon is a small circle beside the name that opens
 * [RoutineIconSheet] (emoji search or a picture).
 */
class EditRoutineActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ROUTINE_ID = "routine_id"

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
    private var allRoutines: List<Routine> = emptyList()

    // Values shown when the screen opened — used to tell whether the user changed
    // a field a child routine was inheriting (null), so inheritance is preserved.
    private var loadedStartHour = 8
    private var loadedEndHour   = 22
    private var loadedThreshold = 5
    private var loadedDays: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7)
    private var startHour: Int = 8
    private var endHour:   Int = 22
    private var selectedDays: MutableSet<Int> = mutableSetOf(1, 2, 3, 4, 5, 6, 7)

    // Icon: an emoji, or a picture (file name in RoutineIcons) shown instead of it
    private var selectedEmoji: String = "🧠"
    private var iconImage: String? = null

    // Where it runs: null = anywhere (or the parent's place for a child routine)
    private var placeId: Long? = null
    private var places: List<Place> = emptyList()

    // Tasks added to the list each time the routine starts
    private val defaultIntentions = mutableListOf<String>()
    private var loadedDefaults: List<String> = emptyList()

    // This routine's own additions to the on-open and allowed app lists
    private var onOpenPackages: Set<String> = emptySet()
    private var loadedOnOpenPackages: Set<String> = emptySet()
    private var allowedPackages: Set<String> = emptySet()
    private var loadedAllowedPackages: Set<String> = emptySet()
    private var globalAllowed: Set<String> = emptySet()
    private var isPro = false

    // Notes form, edited in FormBuilderActivity and saved with the routine
    private var form: RoutineForm? = null

    private val editForm = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val (returned, newForm) = FormBuilderActivity.parseResult(result.data)
            if (returned) { form = newForm; updateFormSummary() }
        }
    }

    private val pickOnOpenApps = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            onOpenPackages = selectedPackages(result.data)
            updateAppSummaries()
        }
    }

    private val pickAllowedApps = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            allowedPackages = selectedPackages(result.data)
            updateAppSummaries()
        }
    }

    private val drawPlace = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val id = PlaceMapActivity.placeIdFrom(result.resultCode, result.data) ?: return@registerForActivityResult
        lifecycleScope.launch {
            places  = configRepository.getPlaces()
            placeId = id
            updatePlaceLabel()
            if (PlaceMapActivity.needsBackground(result.data)) PlaceDialogs.explainBackgroundLocation(this@EditRoutineActivity)
        }
    }

    private val pickPicture = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val name = withContext(Dispatchers.IO) { RoutineIcons.importPicture(applicationContext, uri) }
            if (name == null) {
                Toast.makeText(this@EditRoutineActivity, R.string.icon_picture_failed, Toast.LENGTH_SHORT).show()
            } else {
                iconImage = name
                updateIcon()
            }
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
        supportActionBar?.title = getString(
            if (existingId != null) R.string.edit_routine_title_edit else R.string.edit_routine_title_new
        )

        setupHeaders()
        setupIcon()
        setupTimePickers()
        setupPlacePicker()
        setupApps()
        setupNotes()
        setupSaveButton()
        setupSections()

        // Defaults for a new routine; replaced below when editing
        setupDayChips(selectedDays)
        updateTimeButtonLabels()
        setupThresholdSlider(5)
        renderDefaults()
        updateIcon()

        lifecycleScope.launch {
            allRoutines   = configRepository.routineListFlow.first()
            places        = configRepository.getPlaces()
            globalAllowed = configRepository.getExcludedApps()
            isPro         = configRepository.isProVersion()
            existingId?.let { id ->
                val routine = allRoutines.firstOrNull { it.id == id }
                if (routine == null) { finish(); return@launch }
                showRoutine(routine)
            }
            updatePlaceLabel()
            updateAppSummaries()
        }
    }

    private fun showRoutine(routine: Routine) {
        existingRoutine = routine

        binding.etName.setText(routine.name)
        selectedEmoji = routine.emoji
        iconImage     = routine.iconImage
        startHour     = routine.startHour ?: 8
        endHour       = routine.endHour   ?: 22

        selectedDays = ((routine.schedule as? RoutineSchedule.DaysOfWeek)?.days
            ?: (routine.schedule as? RoutineSchedule.TimedDays)?.days
            ?: setOf(1, 2, 3, 4, 5, 6, 7)).toMutableSet()

        loadedStartHour = startHour
        loadedEndHour   = endHour
        loadedThreshold = routine.alertThresholdMinutes ?: 5
        loadedDays      = selectedDays.toSet()

        placeId = routine.placeId
        form    = routine.form

        defaultIntentions.clear()
        defaultIntentions += routine.defaultIntentions
        loadedDefaults = routine.defaultIntentions

        onOpenPackages        = routine.onOpenPromptOverrides?.add ?: emptySet()
        loadedOnOpenPackages  = onOpenPackages
        allowedPackages       = routine.excludedAppOverrides?.add ?: emptySet()
        loadedAllowedPackages = allowedPackages

        updateIcon()
        setupDayChips(selectedDays)
        updateTimeButtonLabels()
        setupThresholdSlider(loadedThreshold)
        renderDefaults()
        updateFormSummary()
    }

    // ─── Section headers and "?" help ─────────────────────────────────────────

    private fun setupHeaders() {
        header(binding.headerDays,      R.string.edit_routine_days_label,      R.string.edit_routine_days_help)
        header(binding.headerWindow,    R.string.edit_routine_window_label,    R.string.edit_routine_window_help)
        header(binding.headerWhere,     R.string.edit_routine_where_label,     R.string.edit_routine_where_help)
        header(binding.headerDefaults,  R.string.edit_routine_defaults_label,  R.string.edit_routine_defaults_help)
        header(binding.headerThreshold, R.string.edit_routine_threshold_label, R.string.edit_routine_threshold_help)
        header(binding.headerOnOpen,    R.string.edit_routine_on_open_label,   R.string.edit_routine_on_open_help)
        header(binding.headerAllowed,   R.string.edit_routine_allowed_label,   R.string.edit_routine_allowed_help)
        header(binding.headerNotes,     R.string.edit_routine_notes_label,     R.string.edit_routine_notes_help)
    }

    private fun header(h: ViewSectionHeaderBinding, @StringRes label: Int, @StringRes help: Int) {
        val title = getString(label)
        h.tvLabel.text = title
        h.btnHelp.contentDescription = getString(R.string.cd_help, title)
        h.btnHelp.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setMessage(help)
                .setPositiveButton(R.string.help_got_it, null)
                .show()
        }
    }

    // ─── Icon ─────────────────────────────────────────────────────────────────

    private fun setupIcon() {
        binding.iconCircle.setOnClickListener {
            RoutineIconSheet(
                context         = this,
                hasPicture      = iconImage != null,
                onEmoji         = { selectedEmoji = it; iconImage = null; updateIcon() },
                onAddPicture    = {
                    pickPicture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onRemovePicture = { iconImage = null; updateIcon() }
            ).show()
        }
    }

    private fun updateIcon() {
        RoutineIcons.bind(
            binding.tvIcon, binding.ivIcon, selectedEmoji,
            RoutineIcons.load(this, iconImage)
        )
    }

    /** When & where · Check-ins · Tasks & notes: one section shown at a time. */
    private fun setupSections() {
        val sections = mapOf(
            R.id.btnSectionWhen to binding.sectionWhen,
            R.id.btnSectionCheckins to binding.sectionCheckins,
            R.id.btnSectionTasks to binding.sectionTasks
        )
        binding.toggleSection.addOnButtonCheckedListener { _, id, checked ->
            if (checked) sections.forEach { (btn, view) -> view.visibility = if (btn == id) View.VISIBLE else View.GONE }
        }
        binding.btnSaveTop.setOnClickListener { binding.btnSave.performClick() }
    }

    /** Round day pill: filled when the routine runs that day. */
    private fun Chip.setChipStyle() {
        setChipBackgroundColorResource(R.color.day_chip_bg)
        setTextColor(androidx.core.content.ContextCompat.getColorStateList(context, R.color.day_chip_text))
        chipStrokeWidth = 0f
        isCheckedIconVisible = false
        val d = resources.displayMetrics.density
        setEnsureMinTouchTargetSize(false)
        chipMinHeight = 36 * d
        textStartPadding = 0f; textEndPadding = 0f
        chipStartPadding = 0f; chipEndPadding = 0f
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        shapeAppearanceModel = shapeAppearanceModel.withCornerSize(18 * d)
        layoutParams = android.view.ViewGroup.LayoutParams((36 * d).toInt(), (36 * d).toInt())
    }

    // ─── When ─────────────────────────────────────────────────────────────────

    private fun setupDayChips(activeDays: Set<Int>) {
        val labels = mapOf(1 to "Su", 2 to "Mo", 3 to "Tu", 4 to "We", 5 to "Th", 6 to "Fr", 7 to "Sa")
        binding.chipGroupSchedule.removeAllViews()
        labels.forEach { (day, label) ->
            val chip = Chip(this).apply {
                setChipStyle()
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
        binding.btnChoosePlace.setOnClickListener { showPlaceChoices() }
    }

    private val isChildRoutine get() = existingRoutine?.parentId != null

    /** Anywhere (or "same as parent"), each saved place, draw one on a map, or save where you are now. */
    private fun showPlaceChoices() {
        val anywhere = getString(if (isChildRoutine) R.string.edit_routine_where_parent else R.string.edit_routine_where_anywhere)
        val labels = listOf(anywhere) + places.map { it.label } +
            getString(R.string.edit_routine_where_pick_map) + getString(R.string.edit_routine_where_add)
        val checked = places.indexOfFirst { it.id == placeId }.let { if (it < 0) 0 else it + 1 }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_routine_where_label)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                dialog.dismiss()
                when (which) {
                    0 -> { placeId = null; updatePlaceLabel() }
                    labels.lastIndex - 1 -> drawPlace.launch(PlaceMapActivity.newIntent(this))
                    labels.lastIndex -> PlaceDialogs.addPlaceHere(this) { place ->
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

    /** This routine's place, or for a child routine left on "same as parent", the parent's. */
    private fun effectivePlaceId(): Long? = placeId ?: run {
        var parent = allRoutines.firstOrNull { it.id == existingRoutine?.parentId }
        var guard = 0
        while (parent != null && parent.placeId == null && guard++ < 10) parent = allRoutines.firstOrNull { it.id == parent!!.parentId }
        parent?.placeId
    }

    // ─── Default intentions ───────────────────────────────────────────────────

    private fun renderDefaults() {
        val group = binding.chipGroupDefaults
        group.removeAllViews()
        defaultIntentions.forEachIndexed { index, text ->
            group.addView(Chip(this).apply {
                this.text = text
                isCloseIconVisible = true
                closeIconContentDescription = getString(R.string.edit_routine_defaults_remove_cd, text)
                setOnCloseIconClickListener { defaultIntentions.removeAt(index); renderDefaults() }
                setOnClickListener { promptDefault(index) }
            })
        }
        group.addView(Chip(this).apply {
            text = getString(R.string.edit_routine_defaults_add)
            setChipIconResource(R.drawable.ic_add)
            chipIconTint = android.content.res.ColorStateList.valueOf(context.themeColor(androidx.appcompat.R.attr.colorPrimary))
            isChipIconVisible = true
            setOnClickListener { promptDefault(null) }
        })
    }

    /** Adds a default intention, or edits the one at [index]. */
    private fun promptDefault(index: Int?) {
        val dialogBinding = DialogAddIntentionBinding.inflate(layoutInflater)
        index?.let { dialogBinding.etIntentionInput.setText(defaultIntentions[it]) }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.edit_routine_defaults_add_title)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.edit_routine_defaults_add, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        fun commit() {
            val text = dialogBinding.etIntentionInput.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) {
                if (index != null) defaultIntentions[index] = text
                else if (defaultIntentions.none { it.equals(text, ignoreCase = true) }) defaultIntentions += text
                renderDefaults()
            }
            dialog.dismiss()
        }
        dialogBinding.etIntentionInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) { commit(); true } else false
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { commit() }
            dialogBinding.etIntentionInput.requestFocus()
        }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
    }

    // ─── Apps: on-open check-ins and allowed apps ─────────────────────────────

    private fun setupApps() {
        binding.btnChooseOnOpenApps.setOnClickListener {
            pickOnOpenApps.launch(
                ExcludedAppsActivity.pickIntent(
                    this, getString(R.string.edit_routine_on_open_picker_title), onOpenPackages,
                    getString(R.string.excluded_pick_subtitle)
                )
            )
        }
        binding.btnChooseAllowedApps.setOnClickListener {
            pickAllowedApps.launch(
                ExcludedAppsActivity.pickIntent(
                    this, getString(R.string.edit_routine_allowed_picker_title), allowedPackages,
                    getString(R.string.excluded_pick_allowed_subtitle)
                )
            )
        }
    }

    private fun selectedPackages(data: Intent?): Set<String> =
        data?.getStringArrayListExtra(ExcludedAppsActivity.EXTRA_SELECTED)?.toSet() ?: emptySet()

    private fun updateAppSummaries() {
        binding.btnChooseOnOpenApps.text = appNames(onOpenPackages)

        // Allowed apps are a Pro feature, like the list in Settings
        binding.btnChooseAllowedApps.isEnabled = isPro
        binding.btnChooseAllowedApps.text =
            if (isPro) appNames(allowedPackages) else getString(R.string.edit_routine_allowed_pro)
        val everywhere = globalAllowed - allowedPackages
        binding.tvAllowedEverywhere.visibility = if (isPro && everywhere.isNotEmpty()) View.VISIBLE else View.GONE
        if (everywhere.isNotEmpty()) {
            binding.tvAllowedEverywhere.text = getString(R.string.edit_routine_allowed_everywhere, labels(everywhere))
        }
    }

    private fun appNames(packages: Set<String>): String =
        if (packages.isEmpty()) getString(R.string.edit_routine_on_open_none) else labels(packages)

    private fun labels(packages: Set<String>): String = packages.map { pkg ->
        runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrElse { pkg }
    }.sorted().joinToString(", ")

    /** Keeps the stored delta untouched unless the user changed the selection. */
    private fun editedOverrides(stored: ExcludedAppOverrides?, selected: Set<String>, loaded: Set<String>): ExcludedAppOverrides? {
        if (selected == loaded) return stored
        return ExcludedAppOverrides(add = selected, remove = stored?.remove ?: emptySet())
            .takeUnless { it.isEmpty }
    }

    // ─── Notes ────────────────────────────────────────────────────────────────

    private fun setupNotes() {
        binding.btnEditForm.setOnClickListener {
            val title = binding.etName.text?.toString()?.trim().orEmpty()
                .ifEmpty { getString(R.string.edit_routine_title_new) }
            editForm.launch(FormBuilderActivity.intent(this, form, title, hasPlace = effectivePlaceId() != null))
        }
        binding.btnViewNotes.setOnClickListener {
            existingId?.let { startActivity(NotesActivity.viewIntent(this, it)) }
        }
        updateFormSummary()
    }

    /** The notes row reads "Set up notes", or the form's fields and automations. */
    private fun updateFormSummary() {
        val f = form
        if (f == null || f.isEmpty) {
            binding.btnEditForm.setText(R.string.edit_routine_notes_set_up)
            binding.btnViewNotes.visibility = View.GONE
            return
        }
        val parts = mutableListOf(f.fields.joinToString(", ") { it.label })
        val automations = buildList {
            if (f.showLastOnArrive) add(getString(R.string.edit_routine_notes_on_start))
            if (f.askOnLeave) add(getString(R.string.edit_routine_notes_on_end))
        }
        if (automations.isNotEmpty()) parts += automations.joinToString(" · ")
        binding.btnEditForm.text = parts.joinToString("\n")
        binding.btnViewNotes.visibility =
            if (existingId != null && existingRoutine?.form?.isEmpty == false) View.VISIBLE else View.GONE
    }

    // ─── Interval ─────────────────────────────────────────────────────────────

    private fun setupThresholdSlider(initial: Int) {
        binding.sliderThreshold.clearOnChangeListeners()
        binding.sliderThreshold.value = initial.toFloat().coerceIn(1f, 60f)
        updateThresholdLabel(initial)
        binding.sliderThreshold.addOnChangeListener { _, value, _ -> updateThresholdLabel(value.toInt()) }
    }

    private fun updateThresholdLabel(minutes: Int) {
        binding.headerThreshold.tvValue.visibility = View.VISIBLE
        binding.headerThreshold.tvValue.text = resources.getQuantityString(R.plurals.threshold_minutes, minutes, minutes)
    }

    // ─── Save ─────────────────────────────────────────────────────────────────

    private fun setupSaveButton() {
        binding.btnSave.setOnClickListener {
            val name = binding.etName.text?.toString()?.trim()
            if (name.isNullOrEmpty()) { binding.tilName.error = getString(R.string.edit_routine_name_required); return@setOnClickListener }
            binding.tilName.error = null
            if (selectedDays.isEmpty()) { Toast.makeText(this, "Pick at least one day", Toast.LENGTH_SHORT).show(); return@setOnClickListener }

            val threshold = binding.sliderThreshold.value.toInt()
            val existing  = existingRoutine

            // Editing: copy the stored routine so parentId, the manual-active toggle and
            // other untouched fields survive. Fields a child was inheriting stay null unless changed.
            val routine = if (existing != null) {
                existing.copy(
                    name                  = name,
                    emoji                 = selectedEmoji,
                    iconImage             = iconImage,
                    startHour             = keepInherited(existing.startHour, loadedStartHour, startHour),
                    endHour               = keepInherited(existing.endHour, loadedEndHour, endHour),
                    alertThresholdMinutes = keepInherited(existing.alertThresholdMinutes, loadedThreshold, threshold),
                    schedule              = editedSchedule(existing.schedule),
                    excludedAppOverrides  = editedOverrides(existing.excludedAppOverrides, allowedPackages, loadedAllowedPackages),
                    onOpenPromptOverrides = editedOverrides(existing.onOpenPromptOverrides, onOpenPackages, loadedOnOpenPackages),
                    placeId               = placeId,
                    form                  = form,
                    defaultIntentions     = defaultIntentions.toList()
                )
            } else {
                Routine(
                    id                    = System.currentTimeMillis(),
                    name                  = name,
                    emoji                 = selectedEmoji,
                    iconImage             = iconImage,
                    parentId              = null,
                    startHour             = startHour,
                    endHour               = endHour,
                    alertThresholdMinutes = threshold,
                    schedule              = RoutineSchedule.DaysOfWeek(selectedDays.toSet()),
                    excludedAppOverrides  = editedOverrides(null, allowedPackages, emptySet()),
                    onOpenPromptOverrides = editedOverrides(null, onOpenPackages, emptySet()),
                    isManuallyActive      = false,
                    placeId               = placeId,
                    form                  = form,
                    defaultIntentions     = defaultIntentions.toList()
                )
            }

            lifecycleScope.launch {
                configRepository.saveRoutine(routine)
                // Already running: defaults added just now go on the list right away
                // (a routine that starts later gets them from the tracking service).
                val added = routine.defaultIntentions.filter { d -> loadedDefaults.none { it.equals(d, ignoreCase = true) } }
                if (existing != null && added.isNotEmpty() &&
                    configRepository.getActiveResolvedRoutines().any { it.id == routine.id }
                ) configRepository.addDefaultIntentions(added)

                withContext(Dispatchers.IO) {
                    RoutineIcons.deleteUnused(applicationContext, configRepository.routineListFlow.first())
                }
                Toast.makeText(this@EditRoutineActivity,
                    if (existing != null) "Routine updated" else "Routine created",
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
