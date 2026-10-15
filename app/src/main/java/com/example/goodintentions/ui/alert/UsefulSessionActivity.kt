package com.example.goodintentions.ui.alert

import android.content.Intent
import android.os.Bundle
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.data.AppDatabase
import com.example.goodintentions.tracking.UsageTrackingService
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import kotlinx.coroutines.launch

/**
 * Shown when the user taps "Actually doing something useful".
 * Lets them tag what they're doing (for stats) and optionally extend the snooze.
 * AlertActivity already sent a 15-minute snooze before launching this.
 */
class UsefulSessionActivity : AppCompatActivity() {

    companion object {
        /** Routine of the check-in this came from, so the chosen tag lands on that event. */
        const val EXTRA_ROUTINE_ID = "routine_id"
    }

    private var selectedUse: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_useful_session)

        val scrollView = findViewById<ScrollView>(R.id.scrollViewUseful)
        ViewCompat.setOnApplyWindowInsetsListener(scrollView) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            scrollView.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }

        val chipGroup = findViewById<ChipGroup>(R.id.chipGroupUseType)
        val btnSpace  = findViewById<MaterialButton>(R.id.btnGiveSpace)
        val btnNever  = findViewById<MaterialButton>(R.id.btnNevermind)

        val options = listOf(
            getString(R.string.useful_opt_navigation),
            getString(R.string.useful_opt_music),
            getString(R.string.useful_opt_work),
            getString(R.string.useful_opt_reading),
            getString(R.string.useful_opt_messaging),
            getString(R.string.useful_opt_photos),
        )

        options.forEach { label ->
            val chip = Chip(this).apply {
                text        = label
                isCheckable = true
            }
            chip.setOnCheckedChangeListener { _, checked ->
                if (checked) selectedUse = label else if (selectedUse == label) selectedUse = null
            }
            chipGroup.addView(chip)
        }

        // User wants more time -- extend snooze to 30 min
        btnSpace.setOnClickListener {
            startService(UsageTrackingService.snoozeIntent(this, 30))
            saveUseThen { finish() }
        }

        // Changed their mind and is done: no snooze needed, leave the app they were in
        btnNever.setOnClickListener {
            saveUseThen {
                (application as GoodIntentionsApplication).configRepository.setSnoozedUntilMs(0L)
                startActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                finish()
            }
        }
    }

    /** Stores the chosen "what are you doing" tag on the check-in event (for stats). */
    private fun saveUseThen(then: suspend () -> Unit) {
        val routineId = intent.getLongExtra(EXTRA_ROUTINE_ID, -1L)
        lifecycleScope.launch {
            val use = selectedUse
            if (use != null && routineId != -1L) {
                AppDatabase.getDatabase(applicationContext).activityEventDao()
                    .updateLastEventGroundingChoice(routineId, use)
            }
            then()
        }
    }
}
