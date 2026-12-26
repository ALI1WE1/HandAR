package com.handart.ar.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import kotlin.math.max

/**
 * Transparent overlay drawn on top of the GL scene:
 *  - a ring that follows the index fingertip,
 *  - a pinch indicator (ring contracts + inner disc fills with pinch strength),
 *  - a coloured ring around the cursor while a cube is grabbed,
 *  - a circular progress arc for the 1-second fist-hold delete gesture,
 *  - a compact status / hint chip in the top-left corner.
 */
class HudOverlayView(context: Context) : View(context) {

    @Volatile
    var snapshot: HudSnapshot = HudSnapshot()

    var statusText: String = ""
        set(value) {
            if (field != value) {
                field = value
                postInvalidateOnAnimation()
            }
        }

    var uiHidden: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                postInvalidateOnAnimation()
            }
        }

    var insetTop: Int = 0

    private val density = resources.displayMetrics.density

    private fun dp(v: Float): Float = v * density
    private fun sp(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val accent = Color.rgb(124, 231, 255)
    private val amber = Color.rgb(255, 180, 84)
    private val danger = Color.rgb(255, 90, 110)

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = sp(12f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 255, 255, 255)
        textSize = sp(10.5f)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val chipStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = Color.argb(60, 255, 255, 255)
    }
    private val arcRect = RectF()
    private val chipRect = RectF()

    fun submit(snapshot: HudSnapshot) {
        this.snapshot = snapshot
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        val snap = snapshot
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (!uiHidden) {
            for (c in snap.cursors) drawCursor(canvas, c, w, h)
        }
        drawStatusChip(canvas, snap)
    }

    private fun drawCursor(canvas: Canvas, c: HudCursor, w: Float, h: Float) {
        val x = c.cursorU * w
        val y = c.cursorV * h
        val baseR = dp(15f)

        // soft halo so the cursor stays visible on bright backgrounds
        fillPaint.color = Color.argb(34, 255, 255, 255)
        canvas.drawCircle(x, y, baseR + dp(7f), fillPaint)

        if (c.fistActive) {
            // fist-hold delete progress
            arcRect.set(x - dp(27f), y - dp(27f), x + dp(27f), y + dp(27f))
            ringPaint.strokeWidth = dp(5f)
            ringPaint.color = Color.argb(60, 255, 255, 255)
            canvas.drawArc(arcRect, 0f, 360f, false, ringPaint)
            ringPaint.color = if (c.fistProgress > 0.72f) danger else amber
            canvas.drawArc(arcRect, -90f, 360f * c.fistProgress, false, ringPaint)
        } else if (c.grabbing) {
            // grab ring in the colour of the held cube
            arcRect.set(x - dp(25f), y - dp(25f), x + dp(25f), y + dp(25f))
            ringPaint.strokeWidth = dp(3f)
            ringPaint.color = Color.argb(80, 255, 255, 255)
            canvas.drawArc(arcRect, 0f, 360f, false, ringPaint)
            ringPaint.strokeWidth = dp(3.6f)
            ringPaint.color = if (c.grabColor != 0) c.grabColor else accent
            canvas.drawArc(arcRect, -90f, 360f, false, ringPaint)
        }

        // main cursor ring: contracts as the pinch closes
        val radius = baseR - dp(7f) * c.pinchStrength
        ringPaint.strokeWidth = dp(2.2f)
        ringPaint.color = if (c.pinching) accent else Color.argb(235, 255, 255, 255)
        canvas.drawCircle(x, y, radius, ringPaint)

        // pinch indicator: inner disc grows with pinch strength
        if (c.pinchStrength > 0.05f) {
            fillPaint.color = Color.argb((70 + 150 * c.pinchStrength).toInt().coerceIn(0, 255), 124, 231, 255)
            canvas.drawCircle(x, y, dp(4f) + dp(6f) * c.pinchStrength, fillPaint)
        }
        fillPaint.color = Color.WHITE
        canvas.drawCircle(x, y, dp(2f), fillPaint)

        // tiny ticks for the "open palm" HUD-toggle pose
        if (c.open) {
            ringPaint.strokeWidth = dp(1.6f)
            ringPaint.color = Color.argb(110, 255, 255, 255)
            for (i in 0 until 4) {
                val a = Math.toRadians((45 + i * 90).toDouble())
                val cos = kotlin.math.cos(a).toFloat()
                val sin = kotlin.math.sin(a).toFloat()
                canvas.drawLine(
                    x + cos * dp(20f), y + sin * dp(20f),
                    x + cos * dp(25f), y + sin * dp(25f),
                    ringPaint
                )
            }
        }
    }

    private fun drawStatusChip(canvas: Canvas, snap: HudSnapshot) {
        val pad = dp(12f)
        val x0 = dp(14f)
        val y0 = insetTop + dp(12f)

        val lines = ArrayList<String>(4)
        if (snap.handCount == 0) {
            lines.add("● No hands in view — show your hand")
        } else {
            val hs = if (snap.handCount > 1) "hands" else "hand"
            val cs = if (snap.cubeCount == 1) "cube" else "cubes"
            lines.add("● ${snap.handCount} $hs  ·  ${snap.fps} FPS  ·  ${snap.cubeCount} $cs")
        }
        if (snap.selectedId >= 0) lines.add("Selected: Cube #${snap.selectedId} — pinch to grab, fist 1s to delete")
        if (uiHidden) {
            lines.add("UI hidden — hold both open palms apart for 1s to show it again")
        } else {
            lines.add("Pinch on empty space & open → create   ·   Grab → move / rotate / push")
            lines.add("Both hands → scale   ·   Fist 1s → delete")
        }
        if (statusText.isNotEmpty()) lines.add(statusText)

        var textW = 0f
        for (i in lines.indices) {
            val p = if (i == 0) textPaint else smallPaint
            textW = max(textW, p.measureText(lines[i]))
        }
        val lineH = sp(16f)
        val chipW = textW + pad * 2f
        val chipH = lines.size * lineH + pad * 1.6f

        chipRect.set(x0, y0, x0 + chipW, y0 + chipH)
        chipPaint.color = Color.argb(118, 6, 10, 20)
        canvas.drawRoundRect(chipRect, dp(14f), dp(14f), chipPaint)
        canvas.drawRoundRect(chipRect, dp(14f), dp(14f), chipStroke)

        var baseline = y0 + pad * 0.8f + sp(11.5f)
        for (i in lines.indices) {
            val p = if (i == 0) textPaint else smallPaint
            canvas.drawText(lines[i], x0 + pad, baseline, p)
            baseline += lineH
        }
    }
}
