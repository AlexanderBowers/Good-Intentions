package com.example.goodintentions.ui.intentions

import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.config.IntentionItem
import com.example.goodintentions.data.AppDatabase
import com.example.goodintentions.data.IntentionCompleter
import com.google.android.material.button.MaterialButton
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.Date

/**
 * File: app/src/main/java/com/example/goodintentions/ui/intentions/TaskListController.kt
 *
 * The Focus queue on the home screen. The top task is the spotlight card: it's
 * what check-ins show. The rest are "Up next": ↑ promotes one to the spotlight,
 * drag reorders, ✓ marks done (recording how many check-ins it took), ✕ or a left
 * swipe removes without counting it as done. Each task shows how many check-ins
 * it has had so far. Everything saves immediately and can be undone.
 */
class TaskListController(
    private val activity: AppCompatActivity,
    private val views: Views,
    private val snackbarAnchor: View
) {
    /** The views this controller fills (from activity_main.xml). */
    class Views(
        val emptyView: View,
        val spotlightCard: View,
        val spotlightText: TextView,
        val spotlightCount: TextView,
        val spotlightAdded: TextView,
        val spotlightDone: MaterialButton,
        val spotlightRemove: MaterialButton,
        val upNextHeader: View,
        val upNextLabel: TextView,
        val recycler: RecyclerView,
        val input: EditText,
        val addButton: MaterialButton
    )

    private val configRepository = (activity.application as GoodIntentionsApplication).configRepository
    private val database by lazy { AppDatabase.getDatabase(activity.applicationContext) }
    private val completer by lazy { IntentionCompleter(configRepository, database) }

    /** The whole list; index 0 is the spotlight, the adapter shows 1..n. */
    private val intentions = mutableListOf<IntentionItem>()
    private var checkInCounts: Map<String, Int> = emptyMap()
    private val adapter = UpNextAdapter()

    fun attach() {
        views.recycler.layoutManager = LinearLayoutManager(activity)
        views.recycler.adapter = adapter
        attachDragAndSwipe()
        setupInput()
        views.spotlightDone.setOnClickListener { markDone(0) }
        views.spotlightRemove.setOnClickListener { removeAt(0) }
        activity.lifecycleScope.launch {
            configRepository.intentionListFlow
                .combine(database.activityEventDao().checkInCountsByIntention()) { list, counts ->
                    list to counts.associate { it.intentionId to it.count }
                }
                .flowWithLifecycle(activity.lifecycle)
                .collectLatest { (stored, counts) ->
                    intentions.clear()
                    intentions.addAll(stored)
                    checkInCounts = counts
                    render()
                }
        }
    }

    private fun setupInput() {
        views.addButton.isEnabled = false
        views.input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                views.addButton.isEnabled = s?.toString()?.trim()?.isNotEmpty() == true
            }
        })
        views.addButton.setOnClickListener { addFromInput() }
        views.input.setOnEditorActionListener { _, _, _ -> addFromInput(); true }
    }

    private fun addFromInput() {
        val text = views.input.text?.toString()?.trim() ?: return
        if (text.isEmpty()) return
        intentions.add(IntentionItem(text = text, createdAtMs = System.currentTimeMillis()))
        views.input.text?.clear()
        render()
        save()
    }

    // ─── Rendering ───────────────────────────────────────────────────────────

    private fun render() {
        val top = intentions.firstOrNull()
        views.emptyView.visibility = if (top == null) View.VISIBLE else View.GONE
        views.spotlightCard.visibility = if (top == null) View.GONE else View.VISIBLE
        if (top != null) {
            views.spotlightText.text = top.text
            views.spotlightDone.contentDescription = activity.getString(R.string.focus_done_description, top.text)
            views.spotlightRemove.contentDescription = activity.getString(R.string.focus_remove_description, top.text)
            val count = checkInCounts[top.id] ?: 0
            views.spotlightCount.text = activity.resources.getQuantityString(R.plurals.main_checkins_so_far, count, count)
            views.spotlightCount.visibility = if (count > 0) View.VISIBLE else View.GONE
            views.spotlightAdded.text = addedLabel(top.createdAtMs)
        }
        val rest = intentions.size - 1
        views.upNextHeader.visibility = if (rest > 0) View.VISIBLE else View.GONE
        views.upNextLabel.text = activity.getString(R.string.main_up_next, rest.coerceAtLeast(0))
        adapter.notifyDataSetChanged()
    }

    /** "Added today, 9:15 AM" / "Added yesterday, …" / "Added Oct 3"; blank for old items. */
    private fun addedLabel(createdAtMs: Long): String {
        if (createdAtMs <= 0L) return ""
        val time = DateFormat.getTimeFormat(activity).format(Date(createdAtMs))
        return when {
            DateUtils.isToday(createdAtMs) -> activity.getString(R.string.main_added_today, time)
            DateUtils.isToday(createdAtMs + DateUtils.DAY_IN_MILLIS) -> activity.getString(R.string.main_added_yesterday, time)
            else -> activity.getString(R.string.main_added_on,
                DateUtils.formatDateTime(activity, createdAtMs, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH))
        }
    }

    // ─── Actions ─────────────────────────────────────────────────────────────

    /** ↑: make this the task check-ins show. */
    private fun promote(index: Int) {
        if (index <= 0 || index >= intentions.size) return
        intentions.add(0, intentions.removeAt(index))
        render()
        save()
    }

    /** ✓: finished. Records how many check-ins it took, then removes it (undoable). */
    private fun markDone(index: Int) {
        val item = intentions.getOrNull(index) ?: return
        activity.lifecycleScope.launch {
            configRepository.updateIntentionList(intentions.toList()) // persist any pending reorder first
            val undo = completer.complete(item)
            Snackbar.make(snackbarAnchor, activity.getString(R.string.intentions_done, item.text), Snackbar.LENGTH_LONG)
                .setAction(R.string.intentions_undo_remove) { activity.lifecycleScope.launch { completer.undo(undo) } }
                .show()
        }
    }

    /** ✕ / swipe: delete without counting it as done (e.g. added by mistake), undoable. */
    private fun removeAt(index: Int) {
        if (index !in intentions.indices) return
        val removed = intentions.removeAt(index)
        render()
        save()
        Snackbar.make(snackbarAnchor, activity.getString(R.string.intentions_removed, removed.text), Snackbar.LENGTH_LONG)
            .setAction(R.string.intentions_undo_remove) {
                intentions.add(index.coerceAtMost(intentions.size), removed)
                render()
                save()
            }.show()
    }

    private fun save() {
        activity.lifecycleScope.launch { configRepository.updateIntentionList(intentions.toList()) }
    }

    private fun attachDragAndSwipe() {
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            ItemTouchHelper.LEFT
        ) {
            override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
                val fromPos = from.bindingAdapterPosition
                val toPos   = to.bindingAdapterPosition
                if (fromPos == RecyclerView.NO_POSITION || toPos == RecyclerView.NO_POSITION) return false
                Collections.swap(intentions, fromPos + 1, toPos + 1)
                adapter.notifyItemMoved(fromPos, toPos)
                return true
            }

            // Persist the order and renumber on release
            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                recyclerView.post { adapter.notifyDataSetChanged() }
                save()
            }

            override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) removeAt(pos + 1)
            }
        }).attachToRecyclerView(views.recycler)
    }

    // ─── Up next ─────────────────────────────────────────────────────────────

    private inner class UpNextAdapter : RecyclerView.Adapter<UpNextAdapter.ViewHolder>() {

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val number: TextView          = view.findViewById(R.id.tvQueueNumber)
            val name: TextView            = view.findViewById(R.id.tvIntentionName)
            val checkIns: TextView        = view.findViewById(R.id.tvCheckIns)
            val btnPromote: MaterialButton = view.findViewById(R.id.btnPromote)
            val btnDone: MaterialButton    = view.findViewById(R.id.btnDone)
            val btnRemove: MaterialButton  = view.findViewById(R.id.btnRemove)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ViewHolder(
            LayoutInflater.from(parent.context).inflate(R.layout.item_intention, parent, false)
        )

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = intentions[position + 1]
            holder.number.text = (position + 2).toString()
            holder.name.text = item.text
            holder.btnPromote.contentDescription = activity.getString(R.string.focus_promote_description, item.text)
            holder.btnDone.contentDescription = activity.getString(R.string.focus_done_description, item.text)
            holder.btnRemove.contentDescription = activity.getString(R.string.focus_remove_description, item.text)
            val count = checkInCounts[item.id] ?: 0
            holder.checkIns.visibility = if (count > 0) View.VISIBLE else View.GONE
            holder.checkIns.text = activity.resources.getQuantityString(R.plurals.main_checkins_so_far, count, count)

            fun index() = holder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }?.plus(1)
            holder.btnPromote.setOnClickListener { index()?.let(::promote) }
            holder.btnDone.setOnClickListener { index()?.let(::markDone) }
            holder.btnRemove.setOnClickListener { index()?.let(::removeAt) }
        }

        override fun getItemCount() = (intentions.size - 1).coerceAtLeast(0)
    }
}
