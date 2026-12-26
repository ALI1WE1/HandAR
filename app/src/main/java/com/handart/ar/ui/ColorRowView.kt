package com.handart.ar.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.handart.ar.core.AppConfig
import kotlin.math.min

/** Row of colour swatches taken from [AppConfig.PALETTE]. */
class ColorRowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var selectedIndex: Int = -1
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var onColorSelected: ((Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val palette = AppConfig.PALETTE

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = dp(40f).toInt()
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) dp(220f).toInt()
        else MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, resolveSize(desiredH, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val count = palette.size
        val slotW = w / count
        val radius = min(slotW * 0.34f, h * 0.34f)
        val cy = h * 0.5f
        val alpha = if (isEnabled) 255 else 90

        for (i in 0 until count) {
            val cx = slotW * (i + 0.5f)
            val p = palette[i]
            fillPaint.color = Color.argb(alpha, (p[0] * 255f).toInt().coerceIn(0, 255), (p[1] * 255f).toInt().coerceIn(0, 255), (p[2] * 255f).toInt().coerceIn(0, 255))
            canvas.drawCircle(cx, cy, radius, fillPaint)
            if (i == selectedIndex) {
                ringPaint.strokeWidth = dp(2.4f)
                ringPaint.color = Color.WHITE
                canvas.drawCircle(cx, cy, radius + dp(3.5f), ringPaint)
            } else {
                ringPaint.strokeWidth = dp(1.2f)
                ringPaint.color = Color.argb(if (isEnabled) 110 else 40, 255, 255, 255)
                canvas.drawCircle(cx, cy, radius + dp(1.5f), ringPaint)
            }
        }
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val slotW = width.toFloat() / palette.size
                if (slotW <= 0f) return false
                val idx = (event.x / slotW).toInt().coerceIn(0, palette.size - 1)
                if (idx != selectedIndex) {
                    selectedIndex = idx
                    onColorSelected?.invoke(idx)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
