package com.example.goodintentions.ui.notes

import com.example.goodintentions.ui.theme.themeColor

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.example.goodintentions.R
import com.example.goodintentions.config.FieldType
import com.example.goodintentions.config.FormField
import com.example.goodintentions.config.RoutineForm
import com.example.goodintentions.databinding.ActivityFormBuilderBinding
import com.example.goodintentions.databinding.ItemFormFieldEditorBinding
import com.example.goodintentions.databinding.ViewFormInputBinding
import com.example.goodintentions.utils.applySystemBarPadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * File: app/src/main/java/com/example/goodintentions/ui/notes/FormBuilderActivity.kt
 *
 * Builds a routine's notes form: any number of fields (text, number, checklist,
 * table of rows), each renamed, reordered or removed freely, plus checklist items and
 * table columns. Works on a copy and hands the result back to the routine editor,
 * which saves it with the routine (so it also works for a routine not saved yet).
 */
class FormBuilderActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FORM       = "form_json"
        const val EXTRA_TITLE      = "routine_title"
        const val EXTRA_HAS_PLACE  = "has_place"
        /** Result: the form as JSON, or empty when the user removed it. */
        const val RESULT_FORM      = "result_form_json"

        private val json = Json { ignoreUnknownKeys = true }

        fun intent(context: Context, form: RoutineForm?, routineTitle: String, hasPlace: Boolean) =
            Intent(context, FormBuilderActivity::class.java)
                .putExtra(EXTRA_FORM, form?.let { json.encodeToString(it) })
                .putExtra(EXTRA_TITLE, routineTitle)
                .putExtra(EXTRA_HAS_PLACE, hasPlace)

        fun parseResult(data: Intent?): Pair<Boolean, RoutineForm?> {
            val s = data?.getStringExtra(RESULT_FORM) ?: return false to null
            return true to s.takeIf { it.isNotEmpty() }?.let { runCatching { json.decodeFromString<RoutineForm>(it) }.getOrNull() }
        }
    }

    private val notificationPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { }

    private lateinit var binding: ActivityFormBuilderBinding
    private val fields = mutableListOf<FormField>()
    private var original: RoutineForm? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFormBuilderBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.form_builder_title, intent.getStringExtra(EXTRA_TITLE).orEmpty())

        original = intent.getStringExtra(EXTRA_FORM)?.let { runCatching { json.decodeFromString<RoutineForm>(it) }.getOrNull() }
        val restored = savedInstanceState?.getString(EXTRA_FORM)?.let { runCatching { json.decodeFromString<RoutineForm>(it) }.getOrNull() }
        val start = restored ?: original ?: RoutineForm()
        fields += start.fields
        binding.switchShowOnArrive.isChecked = start.showLastOnArrive
        binding.switchAskOnLeave.isChecked = start.askOnLeave
        // These reminders are notifications: ask for permission the moment one is turned on
        listOf(binding.switchShowOnArrive, binding.switchAskOnLeave).forEach { sw ->
            sw.setOnCheckedChangeListener { button, on ->
                if (on && button.isPressed && android.os.Build.VERSION.SDK_INT >= 33 &&
                    androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        binding.tvWhenHint.setText(
            if (intent.getBooleanExtra(EXTRA_HAS_PLACE, false)) R.string.form_builder_when_place else R.string.form_builder_when_time
        )

        binding.btnTemplateClass.setOnClickListener { useTemplate(RoutineForm.classNotes()) }
        binding.btnTemplateWorkout.setOnClickListener { useTemplate(RoutineForm.workout()) }
        binding.btnAddField.setOnClickListener { chooseFieldType() }
        binding.btnSave.setOnClickListener { finishWith(currentForm()) }
        binding.btnRemoveForm.visibility = if (original != null) View.VISIBLE else View.GONE
        binding.btnRemoveForm.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.form_builder_remove_title)
                .setMessage(R.string.form_builder_remove_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.form_builder_remove) { _, _ -> finishWith(null) }
                .show()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentForm() == (original ?: RoutineForm()).let { cleaned(it) }) { finish(); return }
                MaterialAlertDialogBuilder(this@FormBuilderActivity)
                    .setTitle(R.string.form_builder_unsaved_title)
                    .setNegativeButton(R.string.form_builder_discard) { _, _ -> finish() }
                    .setPositiveButton(R.string.form_builder_keep) { _, _ -> finishWith(currentForm()) }
                    .show()
            }
        })
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_FORM, json.encodeToString(rawForm()))
    }

    override fun onSupportNavigateUp(): Boolean { onBackPressedDispatcher.onBackPressed(); return true }

    private fun rawForm() = RoutineForm(fields.toList(), binding.switchShowOnArrive.isChecked, binding.switchAskOnLeave.isChecked)

    private fun currentForm() = cleaned(rawForm())

    /** Fills in blank names and drops empty checklist items / columns. */
    private fun cleaned(form: RoutineForm) = form.copy(fields = form.fields.map { f ->
        val label = f.label.trim().ifEmpty { getString(defaultLabel(f.type)) }
        when (f.type) {
            FieldType.CHECKLIST -> f.copy(label = label, items = f.items.map { it.trim() }.filter { it.isNotEmpty() })
            FieldType.ROWS -> f.copy(label = label, columns = f.columns.map { it.trim() }.filter { it.isNotEmpty() }
                .ifEmpty { listOf(getString(R.string.form_default_column)) })
            else -> f.copy(label = label, unit = f.unit.trim())
        }
    })

    private fun finishWith(form: RoutineForm?) {
        val out = if (form == null || form.isEmpty) "" else json.encodeToString(form)
        setResult(RESULT_OK, Intent().putExtra(RESULT_FORM, out))
        finish()
    }

    private fun useTemplate(template: RoutineForm) {
        fields.clear(); fields += template.fields
        render()
    }

    private fun chooseFieldType() {
        val types = FieldType.values()
        val labels = types.map { getString(typeChoice(it)) }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.form_builder_add_field)
            .setItems(labels) { _, which ->
                val type = types[which]
                fields += FormField(
                    label = "", type = type,
                    items = if (type == FieldType.CHECKLIST) listOf("") else emptyList(),
                    columns = if (type == FieldType.ROWS) listOf("", "") else emptyList()
                )
                render(focusLast = true)
            }
            .show()
    }

    // ─── Rendering ────────────────────────────────────────────────────────────

    private fun render(focusLast: Boolean = false) {
        binding.cardTemplates.visibility = if (fields.isEmpty()) View.VISIBLE else View.GONE
        binding.layoutFields.removeAllViews()
        fields.forEachIndexed { index, field -> binding.layoutFields.addView(fieldCard(index, field, focusLast && index == fields.lastIndex)) }
    }

    private fun indexOf(id: String) = fields.indexOfFirst { it.id == id }

    private fun update(id: String, change: (FormField) -> FormField) {
        val i = indexOf(id)
        if (i >= 0) fields[i] = change(fields[i])
    }

    private fun fieldCard(index: Int, field: FormField, focus: Boolean): View {
        val card = ItemFormFieldEditorBinding.inflate(layoutInflater, binding.layoutFields, false)
        val id = field.id
        card.tvFieldType.text = getString(typeName(field.type))
        card.btnUp.isEnabled = index > 0
        card.btnDown.isEnabled = index < fields.lastIndex
        card.btnUp.setOnClickListener { move(id, -1) }
        card.btnDown.setOnClickListener { move(id, +1) }
        card.btnRemove.setOnClickListener {
            val i = indexOf(id); if (i < 0) return@setOnClickListener
            val removed = fields.removeAt(i)
            render()
            com.google.android.material.snackbar.Snackbar.make(binding.root, R.string.form_builder_field_removed, com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
                .setAction(R.string.form_builder_undo) { fields.add(i.coerceAtMost(fields.size), removed); render() }
                .show()
        }

        val labelInput = input(card.layoutLabel, getString(labelHint(field.type)), field.label, InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        labelInput.et.doAfterTextChanged { t -> update(id) { it.copy(label = t?.toString().orEmpty()) } }
        if (focus) labelInput.et.post { labelInput.et.requestFocus() }

        when (field.type) {
            FieldType.TEXT -> Unit
            FieldType.NUMBER -> {
                val unit = input(card.layoutExtras, getString(R.string.form_builder_unit_hint), field.unit, InputType.TYPE_CLASS_TEXT)
                unit.et.doAfterTextChanged { t -> update(id) { it.copy(unit = t?.toString().orEmpty()) } }
            }
            FieldType.CHECKLIST -> listEditor(
                card, id, R.string.form_builder_items, R.string.form_builder_items_hint, R.string.form_builder_add_item,
                R.string.form_builder_item_hint, get = { it.items }, set = { f, list -> f.copy(items = list) }
            )
            FieldType.ROWS -> listEditor(
                card, id, R.string.form_builder_columns, R.string.form_builder_columns_hint, R.string.form_builder_add_column,
                R.string.form_builder_column_hint, get = { it.columns }, set = { f, list -> f.copy(columns = list) }
            )
        }
        return card.root
    }

    /** Editable list of strings (checklist items or table columns): rename, remove, add. */
    private fun listEditor(
        card: ItemFormFieldEditorBinding, id: String,
        title: Int, hint: Int, addLabel: Int, itemHint: Int,
        get: (FormField) -> List<String>, set: (FormField, List<String>) -> FormField
    ) {
        card.tvExtrasLabel.visibility = View.VISIBLE
        card.tvExtrasLabel.setText(title)
        card.tvExtrasHint.visibility = View.VISIBLE
        card.tvExtrasHint.setText(hint)
        card.btnAddExtra.visibility = View.VISIBLE
        card.btnAddExtra.setText(addLabel)

        fun rebuild(focusIndex: Int = -1) {
            card.layoutExtras.removeAllViews()
            val list = fields.getOrNull(indexOf(id))?.let(get).orEmpty()
            list.forEachIndexed { i, value ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { bottomMargin = dp(6) }
                }
                val box = FrameLayout(row, weight = 1f)
                val inputView = input(box, getString(itemHint, i + 1), value, InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
                inputView.et.doAfterTextChanged { t ->
                    update(id) { f -> set(f, get(f).toMutableList().also { l -> if (i < l.size) l[i] = t?.toString().orEmpty() }) }
                }
                if (i == focusIndex) inputView.et.post { inputView.et.requestFocus() }
                row.addView(rowButton().apply {
                    text = getString(R.string.form_remove_symbol)
                    contentDescription = getString(R.string.form_cd_remove_item)
                    minWidth = 0; minimumWidth = 0
                    setTextColor(themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
                    setOnClickListener {
                        update(id) { f -> set(f, get(f).toMutableList().also { l -> if (i < l.size) l.removeAt(i) }) }
                        rebuild()
                    }
                })
                card.layoutExtras.addView(row)
            }
        }
        card.btnAddExtra.setOnClickListener {
            update(id) { f -> set(f, get(f) + "") }
            rebuild(focusIndex = fields.getOrNull(indexOf(id))?.let(get)?.lastIndex ?: -1)
        }
        rebuild()
    }

    @Suppress("FunctionName")
    private fun FrameLayout(parent: LinearLayout, weight: Float): android.widget.FrameLayout =
        android.widget.FrameLayout(this).also {
            parent.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight))
        }

    private fun move(id: String, by: Int) {
        val i = indexOf(id); val j = i + by
        if (i < 0 || j !in fields.indices) return
        java.util.Collections.swap(fields, i, j)
        render()
    }

    private fun input(parent: ViewGroup, hint: String, value: String, inputFlags: Int): ViewFormInputBinding {
        val b = ViewFormInputBinding.inflate(layoutInflater, parent, true)
        b.til.hint = hint
        b.et.inputType = InputType.TYPE_CLASS_TEXT or inputFlags
        b.et.setText(value)
        return b
    }

    private fun rowButton(): MaterialButton =
        layoutInflater.inflate(R.layout.view_row_button, null, false) as MaterialButton

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun typeName(t: FieldType) = when (t) {
        FieldType.TEXT -> R.string.form_type_text
        FieldType.NUMBER -> R.string.form_type_number
        FieldType.CHECKLIST -> R.string.form_type_checklist
        FieldType.ROWS -> R.string.form_type_rows
    }

    private fun typeChoice(t: FieldType) = when (t) {
        FieldType.TEXT -> R.string.form_choice_text
        FieldType.NUMBER -> R.string.form_choice_number
        FieldType.CHECKLIST -> R.string.form_choice_checklist
        FieldType.ROWS -> R.string.form_choice_rows
    }

    private fun labelHint(t: FieldType) = when (t) {
        FieldType.TEXT -> R.string.form_label_hint_text
        FieldType.NUMBER -> R.string.form_label_hint_number
        FieldType.CHECKLIST -> R.string.form_label_hint_checklist
        FieldType.ROWS -> R.string.form_label_hint_rows
    }

    private fun defaultLabel(t: FieldType) = when (t) {
        FieldType.TEXT -> R.string.form_default_text
        FieldType.NUMBER -> R.string.form_default_number
        FieldType.CHECKLIST -> R.string.form_default_checklist
        FieldType.ROWS -> R.string.form_default_rows
    }
}
