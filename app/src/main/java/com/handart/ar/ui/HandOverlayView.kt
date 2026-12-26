package com.handart.ar.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import com.handart.ar.R
import com.handart.ar.core.SmoothedHand
import com.handart.ar.tracking.HandLandmark

/**
 * Draws everything that sits on top of the camera preview and the floating window:
 *
 *  - the 21-point hand skeleton (21 joints, 21 bones) with a soft glow, per hand;
 *  - the virtual cursor with a pinch-progress ring;
 *  - status line, contextual hint and transient messages.
 *
 * Purely a passive overlay: it never consumes touch input.
 */
class HandOverlayView(context: Context) : View(context) {

    var hands: List<SmoothedHand> = emptyList()
    var cursorVisible = false
    var cursorX = 0f
    var cursorY = 0f
    var pinching = false
    var pinchProgress = 0f
    var hoverKind = 0
    var windowHidden = false
    var trackingStatus: String = "…"
    var fps: Int = 0
    var message: String? = null
    var topInset: Int = 0

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density
    private fun sp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(9f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val bonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.6f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val jointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2.6f)
    }
    private val cursorFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(12.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        color = Color.argb(235, 255, 255, 255)
    }
    private val smallTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(11.5f)
        color = Color.argb(215, 255, 255, 255)
    }
    private val messagePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(15f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = Color.WHITE
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(150, 8, 11, 16)
    }
    private val rect = RectF()

    init {
        setWillNotDraw(false)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawSkeletons(canvas)
        drawCursor(canvas)
        drawStatus(canvas)
        drawHint(canvas)
        drawMessage(canvas)
    }

    // ---------------------------------------------------------------- skeleton

    private fun drawSkeletons(canvas: Canvas) {
        for (hand in hands) {
            val base = if (hand.slot == 1) Color.rgb(79, 216, 255) else Color.rgb(180, 156, 255)
            val points = hand.points

            glowPaint.color = Color.argb(46, Color.red(base), Color.green(base), Color.blue(base))
            bonePaint.color = Color.argb(235, Color.red(base), Color.green(base), Color.blue(base))

            for (c in HandLandmark.CONNECTIONS) {
                val x1 = points[c[0] * 2]
                val y1 = points[c[0] * 2 + 1]
                val x2 = points[c[1] * 2]
                val y2 = points[c[1] * 2 + 1]
                canvas.drawLine(x1, y1, x2, y2, glowPaint)
                canvas.drawLine(x1, y1, x2, y2, bonePaint)
            }

            for (j in 0 until HandLandmark.COUNT) {
                val x = points[j * 2]
                val y = points[j * 2 + 1]
                val isTip = j == HandLandmark.THUMB_TIP || j == HandLandmark.INDEX_TIP ||
                    j == HandLandmark.MIDDLE_TIP || j == HandLandmark.RING_TIP || j == HandLandmark.PINKY_TIP
                jointPaint.color = if (isTip || j == HandLandmark.WRIST) {
                    Color.argb(255, 255, 255, 255)
                } else {
                    Color.argb(235, Color.red(base), Color.green(base), Color.blue(base))
                }
                canvas.drawCircle(x, y, dp(if (isTip || j == HandLandmark.WRIST) 4.6f else 3.2f), jointPaint)
            }
        }
    }

    // ------------------------------------------------------------------ cursor

    private fun drawCursor(canvas: Canvas) {
        if (!cursorVisible) return
        val accent = when {
            pinching -> Color.rgb(79, 216, 255)
            hoverKind == 2 || hoverKind == 3 -> Color.rgb(255, 190, 80)
            hoverKind == 1 -> Color.rgb(79, 216, 255)
            else -> Color.WHITE
        }
        val radius = dp(20f)

        // soft halo
        cursorFill.color = Color.argb(28, Color.red(accent), Color.green(accent), Color.blue(accent))
        canvas.drawCircle(cursorX, cursorY, radius, cursorFill)

        // ring
        cursorPaint.color = Color.argb(235, Color.red(accent), Color.green(accent), Color.blue(accent))
        canvas.drawCircle(cursorX, cursorY, radius, cursorPaint)

        // centre dot
        cursorFill.color = accent
        canvas.drawCircle(cursorX, cursorY, dp(if (pinching) 5f else 3.6f), cursorFill)

        // pinch progress arc (fills clockwise as the thumb approaches the index finger)
        if (pinchProgress > 0.02f) {
            cursorPaint.color = if (pinching) accent else Color.argb(210, 255, 255, 255)
            cursorPaint.strokeWidth = dp(3.6f)
            rect.set(cursorX - radius, cursorY - radius, cursorX + radius, cursorY + radius)
            canvas.drawArc(rect, -90f, 360f * pinchProgress.coerceIn(0f, 1f), false, cursorPaint)
            cursorPaint.strokeWidth = dp(2.6f)
        }

        if (pinching) {
            cursorFill.color = Color.argb(64, Color.red(accent), Color.green(accent), Color.blue(accent))
            canvas.drawCircle(cursorX, cursorY, radius - dp(3f), cursorFill)
        }
    }

    // -------------------------------------------------------------- text chips

    private fun drawStatus(canvas: Canvas) {
        val text = "HandTube  ·  $trackingStatus  ·  $fps fps"
        val x = dp(16f)
        val y = topInset + dp(30f)
        smallTextPaint.color = Color.argb(235, 255, 255, 255)
        canvas.drawText(text, x, y, smallTextPaint)
    }

    private fun drawHint(canvas: Canvas) {
        val text = when {
            hands.isEmpty() -> context.getString(R.string.hint_no_hand)
            windowHidden -> context.getString(R.string.hint_window_hidden)
            else -> context.getString(R.string.hint_controls)
        }
        drawPill(canvas, text, textPaint, (height - dp(34f)).toFloat())
    }

    private fun drawMessage(canvas: Canvas) {
        val text = message ?: return
        drawPill(canvas, text, messagePaint, topInset + dp(78f))
    }

    private fun drawPill(canvas: Canvas, text: String, paint: Paint, centerY: Float) {
        val padH = dp(14f)
        val padV = dp(9f)
        val textW = paint.measureText(text)
        val fm = paint.fontMetrics
        val textH = fm.descent - fm.ascent
        val w = textW + padH * 2
        val h = textH + padV * 2
        val cx = width * 0.5f
        val left = (cx - w * 0.5f).coerceAtLeast(dp(8f))
        val right = (left + w).coerceAtMost(width - dp(8f))
        val top = centerY - h * 0.5f
        rect.set(left, top, right, top + h)
        canvas.drawRoundRect(rect, h * 0.5f, h * 0.5f, pillPaint)
        val baseline = top + padV - fm.ascent
        canvas.drawText(text, (left + right) * 0.5f - textW * 0.5f, baseline, paint)
    }
}
