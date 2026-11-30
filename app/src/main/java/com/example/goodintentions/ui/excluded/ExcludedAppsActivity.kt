package com.example.goodintentions.ui.excluded

import com.example.goodintentions.ui.theme.themeColor
import android.content.Intent
import android.content.pm.ResolveInfo
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.*
import android.widget.*
import androidx.activity.addCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.databinding.ActivityExcludedAppsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.goodintentions.utils.applySystemBarPadding

/**
 * Pro-only screen: "Allowed apps" — apps that never trigger check-ins, in any routine.
 * Also used in pick mode by the routine editor (on-open apps, the routine's allowed apps).
 * Leaving with Back or Up after changing the selection asks whether to save it.
 *
 * Key architectural decision: We use queryIntentActivities(ACTION_MAIN + CATEGORY_LAUNCHER)
 * instead of getInstalledApplications(). This approach:
 *  - Requires NO special permissions (no QUERY_ALL_PACKAGES)
 *  - Returns only user-launchable apps (no system noise)
 *  - Works on all Android versions including Android 11+ package visibility changes
 *  - Passes Google Play's policy review without a declaration
 */
class ExcludedAppsActivity : AppCompatActivity() {

    companion object {
        /**
         * Pick mode: instead of editing the global excluded-apps list, show
         * [EXTRA_SELECTED] as the initial selection and return the user's choice in
         * the result under the same key. Used by EditRoutineActivity for on-open apps.
         */
        const val EXTRA_PICK_MODE = "pick_mode"
        const val EXTRA_SELECTED  = "selected_packages"
        const val EXTRA_TITLE     = "title"
        const val EXTRA_SUBTITLE  = "subtitle"
        /** What a screen reader says for each checkbox (default: allowing the app). */
        const val EXTRA_CHECK_DESCRIPTION = "check_description"

        fun pickIntent(
            context: android.content.Context, title: String, selected: Set<String>,
            subtitle: String? = null, checkDescription: String? = null
        ): Intent =
            Intent(context, ExcludedAppsActivity::class.java)
                .putExtra(EXTRA_PICK_MODE, true)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_SUBTITLE, subtitle)
                .putExtra(EXTRA_CHECK_DESCRIPTION, checkDescription)
                .putStringArrayListExtra(EXTRA_SELECTED, ArrayList(selected))
    }

    private val pickMode get() = intent.getBooleanExtra(EXTRA_PICK_MODE, false)

    data class AppItem(
        val name: String,
        val packageName: String,
        var isExcluded: Boolean
    )

    private lateinit var binding: ActivityExcludedAppsBinding
    private val configRepository get() = (application as GoodIntentionsApplication).configRepository
    private lateinit var adapter: AppAdapter

    private val allApps = mutableListOf<AppItem>()
    private var savedExclusions = emptySet<String>()
    /** True once Save was tapped, so Back during the save doesn't ask again. */
    private var saving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityExcludedAppsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = intent.getStringExtra(EXTRA_TITLE) ?: getString(R.string.excluded_title)
        if (pickMode) binding.tvSubtitle.text =
            intent.getStringExtra(EXTRA_SUBTITLE) ?: getString(R.string.excluded_pick_subtitle)

        val checkDescription = intent.getStringExtra(EXTRA_CHECK_DESCRIPTION) ?: getString(R.string.cd_check_excluded)
        adapter = AppAdapter(checkDescription) { app, isChecked ->
            app.isExcluded = isChecked
        }

        binding.recyclerViewApps.layoutManager = LinearLayoutManager(this)
        binding.recyclerViewApps.adapter = adapter
        binding.recyclerViewApps.setHasFixedSize(true)

        setupSearch()
        loadApps()

        binding.btnSaveExcluded.setOnClickListener {
            saveAndFinish()
        }

        // Back / Up: don't drop a changed selection without asking
        onBackPressedDispatcher.addCallback(this) {
            if (!saving && hasUnsavedChanges()) confirmLeave() else finish()
        }
    }

    private fun currentSelection(): Set<String> = allApps.filter { it.isExcluded }.map { it.packageName }.toSet()

    private fun hasUnsavedChanges(): Boolean = allApps.isNotEmpty() && currentSelection() != savedExclusions

    private fun confirmLeave() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.excluded_unsaved_title)
            .setPositiveButton(R.string.excluded_unsaved_save) { _, _ -> saveAndFinish() }
            .setNegativeButton(R.string.excluded_unsaved_discard) { _, _ -> finish() }
            .show()
    }

    private fun loadApps() {
        binding.progressBar.visibility = View.VISIBLE
        binding.recyclerViewApps.visibility = View.GONE

        lifecycleScope.launch {
            savedExclusions = if (pickMode) {
                intent.getStringArrayListExtra(EXTRA_SELECTED)?.toSet() ?: emptySet()
            } else {
                configRepository.getExcludedApps()
            }

            val apps = withContext(Dispatchers.IO) {
                queryLaunchableApps()
            }

            allApps.clear()
            allApps.addAll(apps)

            binding.progressBar.visibility = View.GONE
            binding.recyclerViewApps.visibility = View.VISIBLE
            updateCount(apps.size)
            adapter.submitList(apps.toList())
        }
    }

    /**
     * Query all apps that appear in the launcher (user-facing apps only).
     * No special permission required.
     */
    private fun queryLaunchableApps(): List<AppItem> {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos: List<ResolveInfo> = packageManager
            .queryIntentActivities(intent, 0)

        return resolveInfos
            .map { ri ->
                val pkgName = ri.activityInfo.packageName
                AppItem(
                    name = ri.loadLabel(packageManager).toString(),
                    packageName = pkgName,
                    isExcluded = savedExclusions.contains(pkgName)
                )
            }
            .filter { it.packageName != packageName }  // Remove ourselves
            .sortedWith(compareByDescending<AppItem> { it.isExcluded }.thenBy { it.name })
    }

    private fun setupSearch() {
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString()?.trim()?.lowercase() ?: ""
                val filtered = if (query.isEmpty()) {
                    allApps.toList()
                } else {
                    allApps.filter {
                        it.name.lowercase().contains(query) ||
                                it.packageName.lowercase().contains(query)
                    }
                }
                adapter.submitList(filtered)
                updateCount(filtered.size)
            }
        })
    }

    private fun saveAndFinish() {
        saving = true
        if (pickMode) {
            val selected = allApps.filter { it.isExcluded }.map { it.packageName }
            setResult(RESULT_OK, Intent().putStringArrayListExtra(EXTRA_SELECTED, ArrayList(selected)))
            finish()
            return
        }
        lifecycleScope.launch {
            val newExclusions = allApps.filter { it.isExcluded }.map { it.packageName }.toSet()
            configRepository.setExcludedApps(newExclusions)

            Snackbar.make(
                binding.root,
                resources.getQuantityString(R.plurals.excluded_saved, newExclusions.size, newExclusions.size),
                Snackbar.LENGTH_SHORT
            ).show()

            // Short delay so user sees the Snackbar before we close
            kotlinx.coroutines.delay(800)
            finish()
        }
    }

    private fun updateCount(n: Int) {
        binding.tvAppCount.text = resources.getQuantityString(R.plurals.excluded_count_listed, n, n)
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    // ─── Adapter ──────────────────────────────────────────────────────────────

    class AppAdapter(
        private val checkDescription: String,
        private val onCheckedChanged: (AppItem, Boolean) -> Unit
    ) : ListAdapter<AppItem, AppAdapter.ViewHolder>(DIFF_CALLBACK) {

        class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val card: com.google.android.material.card.MaterialCardView = view.findViewById(R.id.cardApp)
            val ivIcon: ImageView = view.findViewById(R.id.ivAppIcon)
            val tvName: TextView = view.findViewById(R.id.tvAppName)
            val tvPackage: TextView = view.findViewById(R.id.tvPackageName)
            val cbExclude: CheckBox = view.findViewById(R.id.cbExclude)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_excluded_app, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val app = getItem(position)
            holder.tvName.text = app.name
            val pm = holder.itemView.context.packageManager
            // "Social & video", "Productivity"… (Android's own app category), else the package
            holder.tvPackage.text = runCatching {
                val info = pm.getApplicationInfo(app.packageName, 0)
                android.content.pm.ApplicationInfo.getCategoryTitle(holder.itemView.context, info.category)?.toString()
            }.getOrNull() ?: app.packageName
            holder.ivIcon.setImageDrawable(
                runCatching { pm.getApplicationIcon(app.packageName) }.getOrNull()
            )
            styleSelected(holder, app.isExcluded)

            // Remove listener before setting value to avoid phantom callbacks
            holder.cbExclude.setOnCheckedChangeListener(null)
            holder.cbExclude.isChecked = app.isExcluded
            holder.cbExclude.contentDescription = checkDescription

            holder.cbExclude.setOnCheckedChangeListener { _, isChecked ->
                onCheckedChanged(app, isChecked)
                styleSelected(holder, isChecked)
            }

            // Whole row taps toggle the checkbox too
            holder.itemView.setOnClickListener {
                holder.cbExclude.isChecked = !holder.cbExclude.isChecked
            }
        }

        private fun styleSelected(holder: ViewHolder, selected: Boolean) {
            val ctx = holder.itemView.context
            val density = ctx.resources.displayMetrics.density
            holder.card.strokeColor = ctx.themeColor(
                if (selected) androidx.appcompat.R.attr.colorPrimary
                else com.google.android.material.R.attr.colorOutlineVariant
            )
            holder.card.strokeWidth = ((if (selected) 1.5f else 1f) * density).toInt()
        }

        companion object {
            val DIFF_CALLBACK = object : DiffUtil.ItemCallback<AppItem>() {
                override fun areItemsTheSame(oldItem: AppItem, newItem: AppItem) =
                    oldItem.packageName == newItem.packageName
                override fun areContentsTheSame(oldItem: AppItem, newItem: AppItem) =
                    oldItem == newItem
            }
        }
    }
}