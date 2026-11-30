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
import androidx.recyclerview.widget.ConcatAdapter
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
 *
 * The list is the screen's only scrolling container: [Views.header] (status, setup,
 * spotlight, "Up next" label) is its first item, followed by the Up next rows, so
 * rows are recycled however long the list gets.
 */
class TaskListController(
    private val activity: AppCompatActivity,
    private val views: Views,
    private val snackbarAnchor: View
) {
    /** The views this controller fills (from activity_main.xml). */
    class Views(
        /** Everything above the Up next rows; moved into [recycler] as its first item. */
        val header: View,
        val emptyView: View,
        val spotlightCard: View,
        val spotlightText: TextView,
        val spotlightCount: TextView,
        val spotlightAdded: TextView,
        val spotlightDone: MaterialButton,
        val spotlightRemove: MaterialButton,
        val upNextHeader: View,
        val upNextLabel: TextView,
        /** Floating "Up next: … · 3 more ↓" for when the queue is below the fold. */
        val upNextPeek: MaterialButton,
        /** The add-a-task bar; snackbars sit above it, clear of the bottom navigation. */
        val composer: View,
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
        // Take the header out of the activity layout now, not when the list first lays
        // out: if the header alone is taller than the screen (large font, short phone)
        // the list would get no height, never lay out, and the composer and bottom
        // navigation would be pushed off screen.
        (views.header.parent as? ViewGroup)?.removeView(views.header)
        views.recycler.layoutManager = LinearLayoutManager(activity)
        views.recycler.adapter = ConcatAdapter(HeaderAdapter(views.header), adapter)
        attachDragAndSwipe()
        setupInput()
        views.spotlightDone.setOnClickListener { markDone(0) }
        views.spotlightRemove.setOnClickListener { removeAt(0) }
        views.upNextPeek.setOnClickListener { scrollToUpNext() }
        views.recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) = updatePeekVisibility()
        })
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
        val wasEmpty = intentions.isEmpty()
        intentions.add(IntentionItem(text = text, createdAtMs = System.currentTimeMillis()))
        views.input.text?.clear()
        render()
        save()
        // The first task becomes the spotlight (in view). Later ones go to the end of Up
        // next, usually off screen, so say where it went and offer to show it.
        if (!wasEmpty) {
            snackbar(activity.getString(R.string.focus_added_up_next, text))
                .setAction(R.string.focus_added_show) {
                    views.recycler.smoothScrollToPosition(intentions.size - 1)
                }.show()
        }
    }

    /** A snackbar above the composer (not over the bottom navigation). */
    private fun snackbar(message: String): Snackbar =
        Snackbar.make(snackbarAnchor, message, Snackbar.LENGTH_LONG).setAnchorView(views.composer)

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
        renderPeek()
    }

    /**
     * Shows the floating "Up next: Wash the dishes · 3 more ↓" while the Up next heading
     * is below the visible part of the list. It floats over the list, so showing or
     * hiding it while scrolling doesn't move anything.
     */
    private fun renderPeek() {
        val next = intentions.getOrNull(1)
        if (next == null) { views.upNextPeek.visibility = View.GONE; return }
        val more = intentions.size - 2
        views.upNextPeek.text = if (more == 0) activity.getString(R.string.focus_up_next_peek, next.text)
            else activity.resources.getQuantityString(R.plurals.focus_up_next_peek_more, more, next.text, more)
        views.recycler.post { updatePeekVisibility() }
    }

    /** The list's own bottom padding (from the layout), before room is made for the peek. */
    private var basePaddingBottom = -1

    private fun updatePeekVisibility() {
        val rv = views.recycler
        if (basePaddingBottom < 0) basePaddingBottom = rv.paddingBottom
        val header = views.header
        val hasQueue = intentions.size > 1
        // Header scrolled away (detached): the heading is above, so no peek
        val headingBelow = header.parent === rv &&
            header.top + views.upNextHeader.top + views.upNextLabel.height > rv.height - rv.paddingBottom
        val show = hasQueue && headingBelow
        views.upNextPeek.visibility = if (show) View.VISIBLE else View.GONE
        // While the peek floats over the list, leave room for it so whatever is under it
        // (e.g. the spotlight's Remove button) can be scrolled above it and tapped.
        val d = activity.resources.displayMetrics.density
        val peekRoom = if (show) maxOf(views.upNextPeek.height, (48 * d).toInt()) + (16 * d).toInt() else 0
        val wanted = basePaddingBottom + peekRoom
        if (rv.paddingBottom != wanted) rv.setPadding(rv.paddingLeft, rv.paddingTop, rv.paddingRight, wanted)
    }

    /** Peek tapped: scroll so the Up next heading is at the top. */
    private fun scrollToUpNext() {
        val header = views.header
        if (header.parent !== views.recycler) return
        val gap = (8 * activity.resources.displayMetrics.density).toInt()
        views.recycler.smoothScrollBy(0, header.top + views.upNextHeader.top - views.recycler.paddingTop - gap)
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
            snackbar(activity.getString(R.string.intentions_done, item.text))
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
        snackbar(activity.getString(R.string.intentions_removed, removed.text))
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
        ItemTouchHelper(object : ItemTouchHelper.Callback() {
            /** Only Up next rows drag and swipe; the header item stays put. */
            override fun getMovementFlags(rv: RecyclerView, holder: RecyclerView.ViewHolder): Int =
                if (holder.bindingAdapter === adapter)
                    makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, ItemTouchHelper.LEFT)
                else 0

            override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
                if (to.bindingAdapter !== adapter) return false // can't drop onto the header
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

    // ─── Header ──────────────────────────────────────────────────────────────

    /**
     * Shows [header] (a view inflated with the activity layout) as the list's first
     * item. The holder is never recycled, so it's recreated around the same view
     * when it scrolls back in; the view is detached from wherever it was first.
     */
    private class HeaderAdapter(private val header: View) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            (header.parent as? ViewGroup)?.removeView(header)
            header.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            return object : RecyclerView.ViewHolder(header) {}.apply { setIsRecyclable(false) }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
        override fun getItemCount() = 1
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
