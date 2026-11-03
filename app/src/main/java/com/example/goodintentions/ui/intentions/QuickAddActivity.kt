package com.example.goodintentions.ui.intentions

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.databinding.DialogQuickAddBinding
import com.example.goodintentions.domain.IntentionBatch
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * File: app/src/main/java/com/example/goodintentions/ui/intentions/QuickAddActivity.kt
 *
 * Add several intentions without opening the app: a dialog over whatever is on screen.
 * Opened by the Quick Settings tile and the "Add intentions" app shortcut (both start
 * voice typing straight away), and by sharing text to Good Intentions from another app.
 *
 * Whatever was said or shared is split into tasks (see [IntentionBatch.split]) and shown
 * one per line, so a wrong split ("call Mom" / "Dad") can be fixed by joining the lines
 * before anything is saved. Each non-blank line becomes one task at the end of the list.
 */
class QuickAddActivity : AppCompatActivity() {

    private lateinit var binding: DialogQuickAddBinding
    private var dialog: AlertDialog? = null

    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val heard = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            .orEmpty()
        if (heard.isNotBlank()) appendTasks(heard)
        focusInput()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = DialogQuickAddBinding.inflate(layoutInflater)
        binding.tilQuickAdd.setEndIconOnClickListener { listen() }

        dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.quick_add_title)
            .setView(binding.root)
            .setPositiveButton(R.string.quick_add_add) { _, _ -> save() }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { if (!isChangingConfigurations) finish() }
            .show()

        if (savedInstanceState != null) return // the field restores its own text
        sharedText(intent)?.let { appendTasks(it) }
        if (intent.getBooleanExtra(EXTRA_VOICE, false)) listen() else focusInput()
    }

    override fun onDestroy() {
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        super.onDestroy()
    }

    /** Text shared from another app (a note, a message, a list). */
    private fun sharedText(intent: Intent): String? =
        if (intent.action == Intent.ACTION_SEND) {
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf { it.isNotBlank() }
        } else null

    private fun listen() {
        val voice = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.quick_add_voice_prompt))
        try {
            speech.launch(voice)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.quick_add_no_voice, Toast.LENGTH_LONG).show()
            focusInput()
        }
    }

    /** Adds [phrase]'s tasks as new lines under whatever is already in the field. */
    private fun appendTasks(phrase: String) {
        val tasks = IntentionBatch.split(phrase)
        if (tasks.isEmpty()) return
        val existing = binding.etQuickAdd.text?.toString()?.trimEnd().orEmpty()
        val text = (if (existing.isEmpty()) "" else existing + "\n") + tasks.joinToString("\n")
        binding.etQuickAdd.setText(text)
        binding.etQuickAdd.setSelection(text.length)
    }

    private fun focusInput() {
        binding.etQuickAdd.requestFocus()
        dialog?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    /** One task per non-blank line; saved after this screen closes, then confirmed in a toast. */
    private fun save() {
        val lines = binding.etQuickAdd.text?.toString().orEmpty().lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return
        val app = application as GoodIntentionsApplication
        app.appScope.launch {
            val added = app.configRepository.addIntentions(lines)
            val message = if (added.isEmpty()) app.getString(R.string.quick_add_nothing_new)
                else app.resources.getQuantityString(R.plurals.quick_add_added, added.size, added.size)
            withContext(Dispatchers.Main) { Toast.makeText(app, message, Toast.LENGTH_SHORT).show() }
        }
    }

    companion object {
        private const val EXTRA_VOICE = "com.example.goodintentions.extra.QUICK_ADD_VOICE"

        /** Opens quick add and starts voice typing (tile, app shortcut). */
        fun voiceIntent(context: Context): Intent =
            Intent(context, QuickAddActivity::class.java)
                .setAction(ACTION_QUICK_ADD)
                .putExtra(EXTRA_VOICE, true)

        const val ACTION_QUICK_ADD = "com.example.goodintentions.action.QUICK_ADD"
    }
}
