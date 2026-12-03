package com.niagara.clone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Vertical A–Z rail. At rest it is a thin column on the right edge; while the
 * finger drags, nearby letters bow out to the left and the active one grows —
 * the Niagara-style fan. Reports the active letter and its Y to a listener.
 */
class AzScroller @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var letters: List<String> = emptyList()
        set(value) { field = value; invalidate() }

    /** (letter, yWithinThisView) */
    var onLetter: ((String, Float) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val baseSize = 11f * resources.displayMetrics.scaledDensity
    private val bowMax = 34f * density
    private val padRight = 6f * density

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        isFakeBoldText = true
    }

    private var activeIndex = -1

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val count = letters.size
        if (count == 0) return
        val cellH = height.toFloat() / count
        val maxSize = minOf(baseSize, cellH * 0.9f)
        val rightX = width - padRight

        for (i in 0 until count) {
            var scale = 1f
            var bow = 0f
            if (activeIndex >= 0) {
                val d = abs(i - activeIndex)
                val near = (4 - d).coerceAtLeast(0) / 4f      // 1 at active → 0 far
                bow = near * near * bowMax
                scale = if (i == activeIndex) 1.9f else 1f + near * 0.5f
            }
            paint.textSize = maxSize * scale
            paint.color = if (i == activeIndex) Color.WHITE else Color.parseColor("#9AA3B6")
            val cy = cellH * i + cellH / 2f - (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2f
            canvas.drawText(letters[i], rightX - bow, cy, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val count = letters.size
        if (count == 0) return false
        when (event.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                var idx = (event.y / height * count).toInt()
                if (idx < 0) idx = 0
                if (idx >= count) idx = count - 1
                if (idx != activeIndex) {
                    activeIndex = idx
                    onLetter?.invoke(letters[idx], event.y)
                    invalidate()
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeIndex = -1
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
