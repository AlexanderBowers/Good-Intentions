package com.example.goodintentions.ui.routines

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.goodintentions.databinding.SheetRoutineIconBinding
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * File: app/src/main/java/com/example/goodintentions/ui/routines/RoutineIconSheet.kt
 *
 * The bottom sheet behind the routine icon circle: search the emoji list (or type any
 * emoji with the keyboard), tap one to use it, or use a picture instead.
 */
class RoutineIconSheet(
    context: Context,
    hasPicture: Boolean,
    private val onEmoji: (String) -> Unit,
    onAddPicture: () -> Unit,
    onRemovePicture: () -> Unit
) {
    private val dialog = BottomSheetDialog(context)
    private val binding = SheetRoutineIconBinding.inflate(LayoutInflater.from(context))
    private val adapter = EmojiAdapter { pick(it) }

    init {
        dialog.setContentView(binding.root)
        binding.rvEmoji.layoutManager = GridLayoutManager(context, 7)
        binding.rvEmoji.adapter = adapter
        show("")

        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = show(s?.toString().orEmpty())
        })

        binding.btnRemovePicture.visibility = if (hasPicture) View.VISIBLE else View.GONE
        binding.btnAddPicture.setOnClickListener { dialog.dismiss(); onAddPicture() }
        binding.btnRemovePicture.setOnClickListener { dialog.dismiss(); onRemovePicture() }
    }

    fun show() = dialog.show()

    private fun pick(emoji: String) {
        dialog.dismiss()
        onEmoji(emoji)
    }

    /** Matches for [query]; an emoji typed into the search box comes first. */
    private fun show(query: String) {
        val typed = EmojiCatalog.typedEmoji(query)
        val results = if (typed != null) listOf(typed) else EmojiCatalog.search(query)
        adapter.items = results
        binding.tvNoResults.visibility = if (results.isEmpty()) View.VISIBLE else View.GONE
    }

    private class EmojiAdapter(private val onClick: (String) -> Unit) :
        RecyclerView.Adapter<EmojiAdapter.Holder>() {

        var items: List<String> = emptyList()
            @android.annotation.SuppressLint("NotifyDataSetChanged")
            set(value) { field = value; notifyDataSetChanged() }

        class Holder(val view: TextView) : RecyclerView.ViewHolder(view)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val ctx = parent.context
            val size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 46f, ctx.resources.displayMetrics).toInt()
            val outValue = TypedValue().also { ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true) }
            return Holder(TextView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, size)
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                setBackgroundResource(outValue.resourceId)
            })
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val emoji = items[position]
            holder.view.text = emoji
            holder.view.contentDescription = emoji
            holder.view.setOnClickListener { onClick(emoji) }
        }

        override fun getItemCount() = items.size
    }
}
