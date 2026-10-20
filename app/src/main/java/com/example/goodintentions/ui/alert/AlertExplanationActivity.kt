package com.example.goodintentions.ui.alert

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.text.Html
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import com.example.goodintentions.R
import com.example.goodintentions.databinding.ActivityAlertExplanationBinding
import com.example.goodintentions.ui.theme.themeColor
import com.example.goodintentions.utils.applySystemBarPadding

/**
 * Pause & Reset, opened from a check-in's "30s Stretch & Reset" button. Shows one
 * physical reset idea with a 30-second guided timer. The check-in has already been
 * acknowledged, so this screen records nothing; "Back to it" (or Back) just closes.
 */
class AlertExplanationActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_APP_PACKAGE = "app_package"
        private const val EXTRA_ON_OPEN = "on_open"
        private const val RESET_MS = 30_000L

        /** [onOpen]: the check-in came from opening the app, not from time spent in it. */
        fun newIntent(context: Context, appPackage: String?, onOpen: Boolean = false): Intent =
            Intent(context, AlertExplanationActivity::class.java)
                .putExtra(EXTRA_APP_PACKAGE, appPackage)
                .putExtra(EXTRA_ON_OPEN, onOpen)
    }

    private lateinit var binding: ActivityAlertExplanationBinding
    private var timer: CountDownTimer? = null
    private var tipIndex = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Opened from the check-in, which may be over the lock screen
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(themeColor(R.attr.giAlertTop), themeColor(R.attr.giAlertMid), themeColor(R.attr.giAlertBot))
        )

        binding = ActivityAlertExplanationBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarPadding()

        val appLabel = intent.getStringExtra(EXTRA_APP_PACKAGE)?.takeIf { it.isNotBlank() }?.let { pkg ->
            runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            }.getOrNull()
        }
        val onOpen = intent.getBooleanExtra(EXTRA_ON_OPEN, false)
        binding.tvMessage.text = if (appLabel != null)
            Html.fromHtml(getString(if (onOpen) R.string.pause_message_open else R.string.pause_message_app, appLabel),
                Html.FROM_HTML_MODE_COMPACT)
        else getString(R.string.pause_message)

        val tips = resources.getStringArray(R.array.pause_tips)
        tipIndex = savedInstanceState?.getInt("tip") ?: tips.indices.random()
        binding.tvTip.text = tips[tipIndex]
        binding.btnNewTip.setOnClickListener {
            tipIndex = (tipIndex + 1) % tips.size
            binding.tvTip.text = tips[tipIndex]
        }

        binding.btnStart.setOnClickListener { startReset() }
        binding.btnBack.setOnClickListener { finish() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tip", tipIndex)
    }

    private fun startReset() {
        timer?.cancel()
        binding.btnStart.isEnabled = false
        binding.btnStart.setText(R.string.pause_running)
        binding.progress.visibility = View.VISIBLE
        binding.progress.progress = 0
        timer = object : CountDownTimer(RESET_MS, 100L) {
            override fun onTick(msLeft: Long) {
                val secs = ((msLeft + 999) / 1000).toInt()
                binding.tvTimer.text = String.format(java.util.Locale.US, "00:%02d", secs)
                binding.progress.progress = (((RESET_MS - msLeft) * 300) / RESET_MS).toInt()
            }
            override fun onFinish() {
                binding.tvTimer.text = "00:00"
                binding.progress.progress = 300
                binding.btnStart.isEnabled = true
                binding.btnStart.setText(R.string.pause_again)
                binding.tvTimer.setTextColor(themeColor(R.attr.giAccent))
                binding.tvTip.setText(R.string.pause_done)
            }
        }.start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    override fun onDestroy() {
        timer?.cancel()
        super.onDestroy()
    }
}
