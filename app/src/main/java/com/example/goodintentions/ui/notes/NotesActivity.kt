package com.example.goodintentions.ui.notes

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.text.format.DateUtils
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.config.FieldType
import com.example.goodintentions.config.Routine
import com.example.goodintentions.context.PlaceVisitHandler
import com.example.goodintentions.data.AppDatabase
import com.example.goodintentions.data.FormEntry
import com.example.goodintentions.domain.FilledField
import com.example.goodintentions.domain.FormEntries
import com.example.goodintentions.domain.FormEntryData
import com.example.goodintentions.databinding.ActivityNotesBinding
import com.example.goodintentions.databinding.ItemNoteEntryBinding
import com.example.goodintentions.databinding.ViewFormInputBinding
import com.example.goodintentions.utils.applySystemBarPadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * File: app/src/main/java/com/example/goodintentions/ui/notes/NotesActivity.kt
 *
 * A routine's notes. Reading: the newest entry first ("last time"), then earlier ones,
 * each editable or deletable. Filling in: the routine's form, with numbers and table
 * rows carried over from last time. Opened from the routine list, or from the
 * arrive (read) and leave (fill in) notifications.
 */
class NotesActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_ROUTINE_ID = "routine_id"
        private const val EXTRA_LOG        = "log"

        fun viewIntent(context: Context, routineId: Long) =
            Intent(context, NotesActivity::class.java)
                .putExtra(EXTRA_ROUTINE_ID, routineId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        fun logIntent(context: Context, routineId: Long) =
            viewIntent(context, routineId).putExtra(EXTRA_LOG, true)
    }

    private lateinit var binding: ActivityNotesBinding
    private val dao by lazy { AppDatabase.getDatabase(applicationContext).formEntryDao() }
    private var routine: Routine? = null
    private var entries: List<FormEntry> = emptyList()

    /** Being filled in: the answers so far, and the entry being changed (null = new). */
    private var draft: MutableList<FilledField>? = null
    private var editingEntry: FormEntry? = null
    private var openedToLog = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNotesBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (draft != null && !openedToLog) showReading() else finish()
            }
        })
        binding.btnLogNew.setOnClickListener { startEntry(null) }
        binding.btnSaveEntry.setOnClickListener { saveDraft() }
        load(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        load(intent)
    }

    override fun onSupportNavigateUp(): Boolean { onBackPressedDispatcher.onBackPressed(); return true }

    private fun load(intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ROUTINE_ID, -1L)
        openedToLog = intent.getBooleanExtra(EXTRA_LOG, false)
        lifecycleScope.launch {
            val app = application as GoodIntentionsApplication
            val r = app.configRepository.routineListFlow.first().firstOrNull { it.id == id }
            if (r == null) { finish(); return@launch }
            routine = r
            supportActionBar?.title = getString(R.string.notes_title, r.emoji, r.name)
            if (openedToLog) {
                PlaceVisitHandler.cancelLeaveNotification(this@NotesActivity, r.id)
                entries = dao.entriesFor(r.id).first()
                startEntry(null)
            } else showReading()
            launch { dao.entriesFor(r.id).collectLatest { entries = it; if (draft == null) renderEntries() } }
        }
    }

    // ─── Reading ──────────────────────────────────────────────────────────────

    private fun showReading() {
        draft = null
        editingEntry = null
        openedToLog = false
        binding.layoutEdit.visibility = View.GONE
        binding.layoutView.visibility = View.VISIBLE
        binding.btnLogNew.visibility = if (routine?.hasForm == true) View.VISIBLE else View.GONE
        hideKeyboard()
        renderEntries()
    }

    private fun renderEntries() {
        binding.tvEmpty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        binding.tvEmpty.setText(if (routine?.hasForm == true) R.string.notes_empty else R.string.notes_no_form)
        binding.layoutEntries.removeAllViews()
        entries.forEachIndexed { i, entry ->
            val card = ItemNoteEntryBinding.inflate(layoutInflater, binding.layoutEntries, false)
            val date = DateUtils.formatDateTime(
                this, entry.createdAtMs,
                DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL or DateUtils.FORMAT_SHOW_TIME
            )
            card.tvEntryDate.text = if (i == 0) getString(R.string.notes_last_time, date) else date
            renderReadOnly(card.layoutEntryFields, entry.data())
            card.btnEntryMenu.setOnClickListener { v ->
                PopupMenu(this, v).apply {
                    menu.add(0, 1, 0, R.string.notes_edit)
                    menu.add(0, 2, 1, R.string.notes_delete)
                    setOnMenuItemClickListener {
                        if (it.itemId == 1) startEntry(entry) else deleteEntry(entry)
                        true
                    }
                }.show()
            }
            binding.layoutEntries.addView(card.root)
        }
    }

    private fun renderReadOnly(container: LinearLayout, data: FormEntryData) {
        val answered = data.fields.filter { it.hasContent }
        if (answered.isEmpty()) {
            container.addView(text(getString(R.string.notes_entry_blank), secondary = true))
            return
        }
        answered.forEach { f ->
            container.addView(text(f.label, label = true))
            val body = when (f.type) {
                FieldType.TEXT -> f.text.trim()
                FieldType.NUMBER -> f.text.trim() + if (f.unit.isBlank()) "" else " " + f.unit
                FieldType.CHECKLIST -> f.items.joinToString("\n") { (if (it in f.checked) "✓ " else "○ ") + it }
                FieldType.ROWS -> f.rows.filter { r -> r.any { it.isNotBlank() } }
                    .joinToString("\n") { "• " + FormEntries.rowText(it, f.columns) }
            }
            container.addView(text(body))
        }
    }

    private fun text(value: String, label: Boolean = false, secondary: Boolean = false) = TextView(this).apply {
        text = value
        if (label) {
            setTextAppearance(R.style.TextAppearance_GoodIntentions_Eyebrow)
            setTextColor(getColor(R.color.on_surface_variant))
            setPadding(0, dp(10), 0, dp(2))
        } else {
            textSize = 14f
            setTextColor(getColor(if (secondary) R.color.on_surface_variant else R.color.on_surface))
            setLineSpacing(dp(2).toFloat(), 1f)
        }
    }

    private fun deleteEntry(entry: FormEntry) {
        lifecycleScope.launch {
            dao.delete(entry.id)
            Snackbar.make(binding.root, R.string.notes_deleted, Snackbar.LENGTH_LONG)
                .setAction(R.string.form_builder_undo) { lifecycleScope.launch { dao.insert(entry) } }
                .show()
        }
    }

    // ─── Filling in ───────────────────────────────────────────────────────────

    private fun startEntry(existing: FormEntry?) {
        val r = routine ?: return
        val form = r.form
        if (existing == null && (form == null || form.isEmpty)) { showReading(); return }
        editingEntry = existing
        draft = (existing?.data() ?: FormEntries.blankEntry(form!!, entries.firstOrNull()?.data())).fields.toMutableList()
        binding.layoutView.visibility = View.GONE
        binding.layoutEdit.visibility = View.VISIBLE
        binding.tvEditHint.text = when {
            existing != null -> getString(R.string.notes_editing_hint)
            entries.isNotEmpty() && draft!!.any { it.type == FieldType.ROWS || it.type == FieldType.NUMBER } ->
                getString(R.string.notes_prefilled_hint)
            else -> getString(R.string.notes_new_hint)
        }
        renderInputs()
        binding.scroll.scrollTo(0, 0)
    }

    private fun renderInputs() {
        val fields = draft ?: return
        binding.layoutInputs.removeAllViews()
        fields.forEachIndexed { index, field ->
            when (field.type) {
                FieldType.TEXT -> input(binding.layoutInputs, field.label, field.text,
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                ).apply {
                    et.minLines = 2
                    et.doAfterTextChanged { t -> fields[index] = fields[index].copy(text = t?.toString().orEmpty()) }
                }
                FieldType.NUMBER -> input(binding.layoutInputs,
                    if (field.unit.isBlank()) field.label else "${field.label} (${field.unit.trim()})", field.text,
                    InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                ).apply {
                    et.doAfterTextChanged { t -> fields[index] = fields[index].copy(text = t?.toString().orEmpty()) }
                }
                FieldType.CHECKLIST -> {
                    binding.layoutInputs.addView(sectionLabel(field.label))
                    field.items.forEach { item ->
                        binding.layoutInputs.addView(MaterialCheckBox(this).apply {
                            text = item
                            isChecked = item in field.checked
                            setOnCheckedChangeListener { _, on ->
                                val f = fields[index]
                                fields[index] = f.copy(checked = if (on) f.checked + item else f.checked - item)
                            }
                        })
                    }
                    spacer()
                }
                FieldType.ROWS -> rowsInput(index)
            }
        }
    }

    /** A table: one line of boxes per row (one per column), remove per row, and "Add row". */
    private fun rowsInput(index: Int) {
        val fields = draft ?: return
        val field = fields[index]
        binding.layoutInputs.addView(sectionLabel(field.label))
        // Column names once, above the boxes (hints inside narrow boxes get cut off)
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        field.columns.forEachIndexed { c, column ->
            header.addView(TextView(this).apply {
                text = column
                textSize = 12f
                setTextColor(getColor(R.color.on_surface_variant))
                setPadding(dp(4), 0, 0, dp(2))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, columnWeight(c)).apply { marginEnd = dp(4) })
        }
        header.addView(View(this), LinearLayout.LayoutParams(dp(40), 1))
        binding.layoutInputs.addView(header)
        val rowsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        binding.layoutInputs.addView(rowsBox)

        fun rebuild(focusRow: Int = -1) {
            rowsBox.removeAllViews()
            val f = fields[index]
            f.rows.forEachIndexed { r, cells ->
                val line = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                }
                f.columns.forEachIndexed { c, column ->
                    val box = android.widget.FrameLayout(this)
                    line.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, columnWeight(c))
                        .apply { marginEnd = dp(4) })
                    val looksNumeric = c > 0 && column.lowercase() in setOf("sets", "reps", "weight", "kg", "lb", "lbs", "min", "time", "distance")
                    input(box, null, cells.getOrElse(c) { "" },
                        if (looksNumeric) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                    ).apply {
                        til.isHintEnabled = false
                        et.contentDescription = column
                        if (r == focusRow && c == 0) et.post { et.requestFocus() }
                        et.doAfterTextChanged { t ->
                            val cur = fields[index]
                            val rows = cur.rows.map { it.toMutableList() }.toMutableList()
                            if (r < rows.size) {
                                while (rows[r].size < cur.columns.size) rows[r].add("")
                                rows[r][c] = t?.toString().orEmpty()
                                fields[index] = cur.copy(rows = rows)
                            }
                        }
                    }
                }
                line.addView(rowButton().apply {
                    text = getString(R.string.form_remove_symbol)
                    contentDescription = getString(R.string.notes_cd_remove_row)
                    setTextColor(getColor(R.color.on_surface_variant))
                    setOnClickListener {
                        val cur = fields[index]
                        fields[index] = cur.copy(rows = cur.rows.filterIndexed { i, _ -> i != r })
                        rebuild()
                    }
                })
                rowsBox.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(6) })
            }
        }
        rebuild()
        binding.layoutInputs.addView(rowButton().apply {
            text = getString(R.string.notes_add_row)
            setTextColor(getColor(R.color.primary))
            setOnClickListener {
                val cur = fields[index]
                fields[index] = cur.copy(rows = cur.rows + listOf(List(cur.columns.size) { "" }))
                rebuild(focusRow = fields[index].rows.lastIndex)
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        spacer()
    }

    private fun saveDraft() {
        val r = routine ?: return
        val data = FormEntryData(draft?.toList() ?: return)
        if (!data.hasContent) {
            Snackbar.make(binding.root, R.string.notes_nothing_to_save, Snackbar.LENGTH_SHORT).show()
            return
        }
        val editing = editingEntry
        lifecycleScope.launch {
            if (editing != null) dao.update(editing.copy(valuesJson = data.toJson()))
            else dao.insert(FormEntry(routineId = r.id, createdAtMs = System.currentTimeMillis(), valuesJson = data.toJson()))
            entries = dao.entriesFor(r.id).first()
            showReading()
            Snackbar.make(binding.root, R.string.notes_saved, Snackbar.LENGTH_SHORT).show()
        }
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    /** The first column (usually the name) gets more room. */
    private fun columnWeight(c: Int) = if (c == 0) 1.6f else 1f

    private fun input(parent: ViewGroup, hint: String?, value: String, type: Int): ViewFormInputBinding {
        val b = ViewFormInputBinding.inflate(layoutInflater, parent, false)
        parent.addView(b.root)
        if (parent === binding.layoutInputs) {
            (b.root.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin = dp(12)
        }
        b.til.hint = hint
        b.et.inputType = type
        b.et.setText(value)
        return b
    }

    private fun sectionLabel(label: String) = TextView(this).apply {
        text = label
        textSize = 14f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(getColor(R.color.on_surface))
        setPadding(0, dp(4), 0, dp(6))
    }

    private fun spacer() = binding.layoutInputs.addView(View(this), LinearLayout.LayoutParams(1, dp(12)))

    private fun hideKeyboard() {
        currentFocus?.let {
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .hideSoftInputFromWindow(it.windowToken, 0)
        }
    }

    private fun rowButton(): MaterialButton =
        layoutInflater.inflate(R.layout.view_row_button, null, false) as MaterialButton

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
