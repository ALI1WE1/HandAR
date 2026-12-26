package com.handart.ar.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View

/** Pill-shaped translucent glass button with a soft press state. */
class GlassButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var label: String = ""
        set(value) {
            if (field != value) {
                field = value
                invalidate()
                requestLayout()
            }
        }

    var accent: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density
    private fun sp(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = sp(12.5f)
    }

    init {
        isClickable = true
        isFocusable = true
        setPadding(dp(10f).toInt(), 0, dp(10f).toInt(), 0)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wMode = MeasureSpec.getMode(widthMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val desiredW = (textPaint.measureText(label) + paddingLeft + paddingRight).toInt()
        val desiredH = dp(42f).toInt()
        val w = if (wMode == MeasureSpec.EXACTLY) MeasureSpec.getSize(widthMeasureSpec) else desiredW
        val h = if (hMode == MeasureSpec.EXACTLY) MeasureSpec.getSize(heightMeasureSpec) else desiredH
        setMeasuredDimension(w, h)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = h * 0.5f
        val pressed = isPressed

        if (accent) {
            fillPaint.color = Color.argb(if (pressed) 150 else 96, 124, 231, 255)
            strokePaint.color = Color.argb(if (pressed) 220 else 150, 160, 236, 255)
        } else {
            fillPaint.color = Color.argb(if (pressed) 120 else 44, 255, 255, 255)
            strokePaint.color = Color.argb(if (pressed) 170 else 78, 255, 255, 255)
        }
        canvas.drawRoundRect(0f, 0f, w, h, r, r, fillPaint)
        canvas.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, r, r, strokePaint)

        textPaint.color = Color.argb(if (pressed) 255 else 240, 255, 255, 255)
        val fm = textPaint.fontMetrics
        val baseline = h * 0.5f - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText(label, w * 0.5f, baseline, textPaint)
    }
}
