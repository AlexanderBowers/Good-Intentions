package com.example.goodintentions.ui.alert

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.goodintentions.R
import com.example.goodintentions.tracking.AlertTriggerBundle
import com.example.goodintentions.tracking.UsageTrackingService
import com.example.goodintentions.utils.applySystemBarPadding

class AlertExplanationActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_BUNDLE = "alert_trigger_bundle"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // ✅ Show over lockscreen ONLY while visible (Play‑compliant)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        // ✅ Modern, type‑safe Parcelable extraction
        val bundle: AlertTriggerBundle? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(EXTRA_BUNDLE, AlertTriggerBundle::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(EXTRA_BUNDLE)
            }

        if (bundle == null) {
            finish()
            return
        }

        setContentView(R.layout.activity_alert_explanation)
        findViewById<android.view.View>(android.R.id.content).applySystemBarPadding()

        val titleText: TextView = findViewById(R.id.alertTitle)
        val messageText: TextView = findViewById(R.id.alertMessage)
        val tipText: TextView = findViewById(R.id.alertTip)
        val dismissButton: Button = findViewById(R.id.dismissButton)
        val snoozeButton: Button = findViewById(R.id.snoozeButton)

        titleText.text = "Pause & Check In"

        val appLabel = runCatching {
            packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(bundle.distractingApp, 0)
            ).toString()
        }.getOrElse { bundle.distractingApp }

        messageText.text =
            "You've been in $appLabel for a while.\n\n" +
                    "This isn't a failure — just a moment to choose what comes next."

        if (bundle.userWasStill && bundle.requiresMovement) {
            tipText.visibility = TextView.VISIBLE
            tipText.text = "Tip: a quick stretch or walk can help reset focus."
        } else {
            tipText.visibility = TextView.GONE
        }

        dismissButton.setOnClickListener {
            finish()
        }

        snoozeButton.setOnClickListener {
            startService(UsageTrackingService.snoozeIntent(this, 10))
            finish()
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    override fun onStop() {
        super.onStop()
        // Prevent lingering presence if user leaves immediately
        finish()
    }
}
