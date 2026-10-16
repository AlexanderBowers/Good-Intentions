package com.example.goodintentions.ui.intentions

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.config.ConfigRepository
import com.example.goodintentions.config.IntentionItem
import com.example.goodintentions.databinding.ActivityIntentionListBinding
import com.example.goodintentions.utils.applySystemBarPadding
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Collections

/**
 * File: app/src/main/java/com/example/goodintentions/ui/intentions/IntentionListActivity.kt
 *
 * "My intentions". The top item is what check-ins show ("On your list right now"),
 * so it is outlined and labelled. Reorder by dragging or with ↑ (move to top);
 * remove with ✕ or a left swipe (both undoable). Changes save immediately.
 */
class IntentionListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityIntentionListBinding
    private lateinit var configRepository: ConfigRepository
    private lateinit var adapter: IntentionAdapter

    private val intentions = mutableListOf<IntentionItem>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityIntentionListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        configRepository = (application as GoodIntentionsApplication).configRepository
        adapter = IntentionAdapter(
            items      = intentions,
            onPromote  = ::promote,
            onDone     = ::markDone
        )

        binding.recyclerViewIntentions.layoutManager = LinearLayoutManager(this)
        binding.recyclerViewIntentions.adapter = adapter

        attachDragAndSwipe()
        setupAddButton()
        observeIntentions()
        binding.btnSaveIntentions.setOnClickListener { saveNow(); finish() }
    }

    private fun observeIntentions() {
        lifecycleScope.launch {
            configRepository.intentionListFlow.flowWithLifecycle(lifecycle).collectLatest { stored ->
                intentions.clear()
                intentions.addAll(stored)
                adapter.notifyDataSetChanged()
                updateEmptyState()
            }
        }
    }

    private fun setupAddButton() {
        binding.btnAddIntention.isEnabled = false
        binding.etNewIntention.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                binding.btnAddIntention.isEnabled = s?.toString()?.trim()?.isNotEmpty() == true
            }
        })
        binding.btnAddIntention.setOnClickListener { addFromInput() }
        binding.etNewIntention.setOnEditorActionListener { _, _, _ -> addFromInput(); true }
    }

    private fun addFromInput() {
        val text = binding.etNewIntention.text?.toString()?.trim() ?: return
        if (text.isEmpty()) return
        intentions.add(IntentionItem(text = text, createdAtMs = System.currentTimeMillis()))
        adapter.notifyItemInserted(intentions.size - 1)
        binding.etNewIntention.text?.clear()
        updateEmptyState()
        saveNow()
    }

    /** ↑: make this the item check-ins show. */
    private fun promote(position: Int) {
        if (position <= 0 || position >= intentions.size) return
        intentions.add(0, intentions.removeAt(position))
        adapter.notifyDataSetChanged() // the "Shown on check-ins" highlight moves too
        saveNow()
    }

    /**
     * ✓: the task is finished. Records how many check-ins it took (weekly overview),
     * then removes it, with undo.
     */
    private fun markDone(position: Int) {
        val item = intentions.getOrNull(position) ?: return
        val completer = com.example.goodintentions.data.IntentionCompleter(
            configRepository,
            com.example.goodintentions.data.AppDatabase.getDatabase(applicationContext)
        )
        lifecycleScope.launch {
            configRepository.updateIntentionList(intentions.toList()) // persist any pending reorder first
            val undo = completer.complete(item)
            Snackbar.make(binding.root, getString(R.string.intentions_done, item.text), Snackbar.LENGTH_LONG)
                .setAction(R.string.intentions_undo_remove) { lifecycleScope.launch { completer.undo(undo) } }
                .show()
        }
    }

    /** Swipe: delete without counting it as done (e.g. added by mistake), with undo. */
    private fun removeAt(position: Int) {
        if (position !in intentions.indices) return
        val removed = intentions.removeAt(position)
        adapter.notifyDataSetChanged()
        updateEmptyState()
        saveNow()
        Snackbar.make(binding.root, getString(R.string.intentions_removed, removed.text), Snackbar.LENGTH_LONG)
            .setAction(R.string.intentions_undo_remove) {
                intentions.add(position.coerceAtMost(intentions.size), removed)
                adapter.notifyDataSetChanged()
                updateEmptyState()
                saveNow()
            }.show()
    }

    private fun saveNow() {
        lifecycleScope.launch { configRepository.updateIntentionList(intentions.toList()) }
    }

    override fun onSupportNavigateUp(): Boolean {
        saveNow()
        onBackPressedDispatcher.onBackPressed()
        return true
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
                Collections.swap(intentions, fromPos, toPos)
                adapter.notifyItemMoved(fromPos, toPos)
                return true
            }

            // Persist the order and refresh the "shown on check-ins" highlight on release
            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                recyclerView.post { adapter.notifyDataSetChanged() }
                saveNow()
            }

            override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) removeAt(pos)
            }
        }).attachToRecyclerView(binding.recyclerViewIntentions)
    }

    private fun updateEmptyState() {
        binding.tvEmpty.visibility     = if (intentions.isEmpty()) View.VISIBLE else View.GONE
        binding.tvSwipeHint.visibility = if (intentions.isNotEmpty()) View.VISIBLE else View.GONE
    }

    class IntentionAdapter(
        private val items: MutableList<IntentionItem>,
        private val onPromote: (Int) -> Unit,
        private val onDone: (Int) -> Unit
    ) : RecyclerView.Adapter<IntentionAdapter.ViewHolder>() {

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val card: MaterialCardView    = view.findViewById(R.id.cardRow)
            val tvName: TextView          = view.findViewById(R.id.tvIntentionName)
            val tvTopLabel: TextView      = view.findViewById(R.id.tvTopLabel)
            val btnPromote: MaterialButton = view.findViewById(R.id.btnPromote)
            val btnRemove: MaterialButton  = view.findViewById(R.id.btnRemove)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ViewHolder(
            LayoutInflater.from(parent.context).inflate(R.layout.item_intention, parent, false)
        )

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val context = holder.itemView.context
            val isTop   = position == 0
            holder.tvName.text           = items[position].text
            holder.tvTopLabel.visibility = if (isTop) View.VISIBLE else View.GONE
            holder.btnPromote.visibility = if (isTop) View.GONE else View.VISIBLE

            val density = context.resources.displayMetrics.density
            holder.card.strokeColor = ContextCompat.getColor(context, if (isTop) R.color.primary else R.color.outline_variant)
            holder.card.strokeWidth = ((if (isTop) 1.5f else 1f) * density).toInt()

            holder.btnPromote.setOnClickListener {
                holder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }?.let(onPromote)
            }
            holder.btnRemove.setOnClickListener {
                holder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }?.let(onDone)
            }
        }

        override fun getItemCount() = items.size
    }
}
