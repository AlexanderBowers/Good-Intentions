package com.example.goodintentions.ui.settings

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.example.goodintentions.R
import com.example.goodintentions.ui.theme.Appearance
import com.example.goodintentions.ui.theme.FontPairing
import com.example.goodintentions.ui.theme.Palette
import com.example.goodintentions.ui.theme.ThemeMode
import com.example.goodintentions.ui.theme.themeColor
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView

/**
 * File: app/src/main/java/com/example/goodintentions/ui/settings/AppearancePicker.kt
 *
 * Settings > Appearance: theme (System / Light / Dark), one swatch per palette
 * and one row per font pairing (its sample drawn in that pairing's fonts).
 * Choosing anything applies immediately through [Appearance].
 */
class AppearancePicker(
    private val activity: Activity,
    private val toggleMode: MaterialButtonToggleGroup,
    private val paletteRow: LinearLayout,
    private val fontList: LinearLayout
) {
    private val density = activity.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    fun bind() {
        bindMode()
        bindPalettes()
        bindFonts()
    }

    private fun bindMode() {
        val ids = mapOf(
            ThemeMode.SYSTEM to R.id.btnModeSystem,
            ThemeMode.LIGHT to R.id.btnModeLight,
            ThemeMode.DARK to R.id.btnModeDark
        )
        toggleMode.check(ids.getValue(Appearance.mode(activity)))
        toggleMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            ids.entries.firstOrNull { it.value == checkedId }?.key?.let { Appearance.setMode(activity, it) }
        }
    }

    private fun bindPalettes() {
        paletteRow.removeAllViews()
        val current = Appearance.palette(activity)
        Palette.entries.forEach { palette ->
            val preview = Appearance.previewContext(activity, palette)
            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                isClickable = true
                isFocusable = true
                contentDescription = palette.label
                setBackgroundResource(android.R.color.transparent)
                setOnClickListener { Appearance.setPalette(activity, palette) }
            }
            column.addView(SwatchView(activity).apply {
                primary   = preview.themeColor(androidx.appcompat.R.attr.colorPrimary)
                container = preview.themeColor(com.google.android.material.R.attr.colorPrimaryContainer)
                accent    = preview.themeColor(R.attr.giAccent)
                ring      = if (palette == current) activity.themeColor(com.google.android.material.R.attr.colorOnSurface) else 0
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            })
            column.addView(TextView(activity).apply {
                text = palette.short
                textSize = 10f
                maxLines = 1
                gravity = Gravity.CENTER
                setTextColor(activity.themeColor(
                    if (palette == current) com.google.android.material.R.attr.colorOnSurface
                    else com.google.android.material.R.attr.colorOnSurfaceVariant))
                if (palette == current) setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(4), 0, 0)
            })
            paletteRow.addView(column)
        }
    }

    private fun bindFonts() {
        fontList.removeAllViews()
        val current = Appearance.font(activity)
        FontPairing.entries.forEach { font ->
            val selected = font == current
            val display = ResourcesCompat.getFont(activity, font.display)
            val body = ResourcesCompat.getFont(activity, font.body)
            val card = MaterialCardView(activity).apply {
                radius = dp(14).toFloat()
                cardElevation = 0f
                strokeWidth = if (selected) dp(2) else dp(1)
                strokeColor = activity.themeColor(
                    if (selected) androidx.appcompat.R.attr.colorPrimary
                    else com.google.android.material.R.attr.colorOutlineVariant)
                setCardBackgroundColor(activity.themeColor(
                    if (selected) com.google.android.material.R.attr.colorPrimaryContainer
                    else com.google.android.material.R.attr.colorSurface))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
                isClickable = true
                isFocusable = true
                setOnClickListener { Appearance.setFont(activity, font) }
            }
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            row.addView(TextView(activity).apply {
                text = activity.getString(R.string.appearance_font_sample)
                typeface = display
                textSize = 24f
                setTextColor(activity.themeColor(com.google.android.material.R.attr.colorOnSurface))
                layoutParams = LinearLayout.LayoutParams(dp(48), LinearLayout.LayoutParams.WRAP_CONTENT)
            })
            val texts = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            texts.addView(TextView(activity).apply {
                text = font.label
                typeface = display
                textSize = 16f
                setTextColor(activity.themeColor(com.google.android.material.R.attr.colorOnSurface))
            })
            texts.addView(TextView(activity).apply {
                text = font.detail
                typeface = body
                textSize = 12f
                setTextColor(activity.themeColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            })
            row.addView(texts)
            if (selected) row.addView(TextView(activity).apply {
                text = "✓"
                textSize = 18f
                setTextColor(activity.themeColor(androidx.appcompat.R.attr.colorPrimary))
                setTypeface(typeface, Typeface.BOLD)
            })
            card.addView(row)
            fontList.addView(card)
        }
    }

    /** A round swatch: primary on the left, its container on the right, a dot of accent. */
    private class SwatchView(context: Context) : View(context) {
        var primary = 0
        var container = 0
        var accent = 0
        var ring = 0
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val oval = RectF()

        override fun onDraw(canvas: Canvas) {
            val d = resources.displayMetrics.density
            val inset = 5 * d
            oval.set(inset, inset, width - inset, height - inset)
            paint.style = Paint.Style.FILL
            paint.color = container; canvas.drawArc(oval, -90f, 180f, true, paint)
            paint.color = primary;   canvas.drawArc(oval, 90f, 180f, true, paint)
            paint.color = accent
            canvas.drawCircle(oval.centerX() + oval.width() * 0.22f, oval.centerY() + oval.height() * 0.22f, 4.5f * d, paint)
            if (ring != 0) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2 * d
                paint.color = ring
                canvas.drawCircle(width / 2f, height / 2f, width / 2f - d, paint)
            }
        }
    }
}
