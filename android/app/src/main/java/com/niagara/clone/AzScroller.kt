package com.niagara.clone

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/** A vertical A–Z rail. Touch/drag reports the letter under the finger. */
class AzScroller @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var letters: List<String> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    var onLetter: ((String) -> Unit)? = null

    private val maxTextSize = 11f * resources.displayMetrics.scaledDensity

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8A93A6")
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        textSize = maxTextSize
    }

    private var lastIndex = -1

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val count = letters.size
        if (count == 0) return
        val cellH = height.toFloat() / count
        // Shrink letters so a long A–Z list never overlaps.
        paint.textSize = minOf(maxTextSize, cellH * 0.82f)
        val cx = width / 2f
        val fm = paint.fontMetrics
        for (i in 0 until count) {
            val cy = cellH * i + cellH / 2f - (fm.ascent + fm.descent) / 2f
            canvas.drawText(letters[i], cx, cy, paint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val count = letters.size
        if (count == 0) return false
        when (event.action) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_MOVE -> {
                var idx = (event.y / height * count).toInt()
                if (idx < 0) idx = 0
                if (idx >= count) idx = count - 1
                if (idx != lastIndex) {
                    lastIndex = idx
                    onLetter?.invoke(letters[idx])
                }
                return true
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                lastIndex = -1
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
