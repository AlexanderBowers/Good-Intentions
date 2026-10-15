package com.example.goodintentions.ui.intentions

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.*
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.goodintentions.GoodIntentionsApplication
import androidx.recyclerview.widget.*
import com.example.goodintentions.config.ConfigRepository
import com.example.goodintentions.config.IntentionItem
import com.example.goodintentions.databinding.ActivityIntentionListBinding
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Collections
import com.example.goodintentions.utils.applySystemBarPadding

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
        adapter = IntentionAdapter(intentions)

        // LayoutManager before any data reaches the adapter
        binding.recyclerViewIntentions.layoutManager = LinearLayoutManager(this)
        binding.recyclerViewIntentions.adapter = adapter
        binding.recyclerViewIntentions.setHasFixedSize(false)

        attachDragAndSwipe()
        setupAddButton()
        observeIntentions()
        setupSaveButton()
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
        intentions.add(IntentionItem(text = text))
        adapter.notifyItemInserted(intentions.size - 1)
        binding.etNewIntention.text?.clear()
        binding.btnAddIntention.isEnabled = false
        updateEmptyState()
        saveNow()
    }

    private fun setupSaveButton() {
        binding.btnSaveIntentions.setOnClickListener { saveNow(); finish() }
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

            // ── FIX: persist order when the user releases the dragged item ──
            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                saveNow()
            }

            override fun onSwiped(holder: RecyclerView.ViewHolder, direction: Int) {
                val pos = holder.bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return
                val removed = intentions[pos]
                intentions.removeAt(pos)
                adapter.notifyItemRemoved(pos)
                updateEmptyState()
                saveNow()
                Snackbar.make(binding.root, "'${removed.text}' removed", Snackbar.LENGTH_LONG)
                    .setAction(getString(com.example.goodintentions.R.string.intentions_undo_remove)) {
                        intentions.add(pos.coerceAtMost(intentions.size), removed)
                        adapter.notifyItemInserted(pos.coerceAtMost(intentions.size - 1))
                        updateEmptyState()
                        saveNow()
                    }.show()
            }
        }).attachToRecyclerView(binding.recyclerViewIntentions)
    }

    private fun updateEmptyState() {
        binding.tvEmpty.visibility     = if (intentions.isEmpty()) View.VISIBLE else View.GONE
        binding.tvSwipeHint.visibility = if (intentions.isNotEmpty()) View.VISIBLE else View.GONE
    }

    class IntentionAdapter(private val items: MutableList<IntentionItem>) :
        RecyclerView.Adapter<IntentionAdapter.ViewHolder>() {

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val tvName: TextView = view.findViewById(com.example.goodintentions.R.id.tvIntentionName)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ViewHolder(
            LayoutInflater.from(parent.context)
                .inflate(com.example.goodintentions.R.layout.item_intention, parent, false)
        )

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.tvName.text = items[position].text
        }

        override fun getItemCount() = items.size
    }
}