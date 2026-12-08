package com.example.goodintentions.ui.alert

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.example.goodintentions.ui.theme.themeColor

/**
 * The check-in's outer breathing ring: a smooth filled circle, in the palette's primary
 * color unless the check-in kind sets its own ([ringColor]).
 */
class HaloRingView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.themeColor(androidx.appcompat.R.attr.colorPrimary)
    }

    var ringColor: Int
        get() = paint.color
        set(value) { paint.color = value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        canvas.drawCircle(width / 2f, height / 2f, minOf(width, height) / 2f, paint)
    }
}
