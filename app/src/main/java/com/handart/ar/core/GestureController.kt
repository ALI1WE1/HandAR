package com.handart.ar.core

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import com.handart.ar.tracking.HandLandmark
import com.handart.ar.ui.YouTubeWindowView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Turns smoothed hand skeletons into pointer + touch input for the floating YouTube window.
 *
 * Gestures
 *  - index fingertip moves the cursor (amplified around the screen centre by [AppConfig.CURSOR_GAIN]);
 *  - **pinch** = tap. While the pinch is held the cursor follows the **wrist** (not the bending
 *    index finger), so dragging is stable: hold + move scrolls the page, moves the window
 *    (title bar) or resizes it (corner handle);
 *  - **fist held** = play / pause;
 *  - **two spread open palms held** = show / hide the window.
 *
 * All methods run on the UI thread at display refresh rate (see MainActivity).
 */
class GestureController(private val window: YouTubeWindowView) {

    private enum class Mode { NONE, WEBVIEW, MOVE, RESIZE, BUTTON }

    // ---- published state (read by the overlay)
    var cursorX = 0f
        private set
    var cursorY = 0f
        private set
    var cursorVisible = false
        private set
    var pinching = false
        private set
    var pinchProgress = 0f
        private set

    /** 0 = nothing, 1 = window content, 2 = title bar / button, 3 = resize handle. */
    var hoverKind = 0
        private set

    var message: String? = null
        private set

    // ---- internals
    private val cursorFx = OneEuroFilter(AppConfig.CURSOR_MIN_CUTOFF, AppConfig.CURSOR_BETA)
    private val cursorFy = OneEuroFilter(AppConfig.CURSOR_MIN_CUTOFF, AppConfig.CURSOR_BETA)
    private var cursorInitialized = false
    private var lastPrimarySeen = -100f
    private var prevPinching = false

    private var mode = Mode.NONE
    private var anchorCursorX = 0f
    private var anchorCursorY = 0f
    private var anchorWristX = 0f
    private var anchorWristY = 0f
    private var dragStarted = false
    private var downTime = 0L
    private var downButton = YouTubeWindowView.BUTTON_NONE
    private var startW = 0
    private var startH = 0
    private var startX = 0f
    private var startY = 0f

    private var fistHold = 0f
    private var fistFired = false
    private var palmHold = 0f
    private var palmFired = false
    private var messageUntil = 0f

    private val tmp = FloatArray(2)
    private var screenW = 1
    private var screenH = 1

    /** Resets every transient state (camera paused, window hidden, activity stopped). */
    fun reset() {
        abortPinch()
        cursorVisible = false
        pinching = false
        pinchProgress = 0f
        hoverKind = 0
        cursorInitialized = false
        cursorFx.reset()
        cursorFy.reset()
        lastPrimarySeen = -100f
        prevPinching = false
        fistHold = 0f
        fistFired = false
        palmHold = 0f
        palmFired = false
        window.setHover(YouTubeWindowView.BUTTON_NONE, false)
        window.setPressedButton(YouTubeWindowView.BUTTON_NONE)
    }

    fun update(hands: List<SmoothedHand>, tSec: Float, dt: Float, w: Int, h: Int) {
        screenW = max(1, w)
        screenH = max(1, h)
        if (message != null && tSec > messageUntil) message = null

        val primary = hands.firstOrNull { it.slot == 1 } ?: hands.firstOrNull()
        if (primary == null) {
            if (prevPinching || mode != Mode.NONE) abortPinch()
            prevPinching = false
            cursorVisible = false
            pinching = false
            pinchProgress = 0f
            hoverKind = 0
            window.setHover(YouTubeWindowView.BUTTON_NONE, false)
            fistHold = 0f
            fistFired = false
            palmHold = 0f
            palmFired = false
            return
        }

        if (tSec - lastPrimarySeen > AppConfig.HAND_LOST_SECONDS) {
            cursorInitialized = false
            cursorFx.reset()
            cursorFy.reset()
        }
        lastPrimarySeen = tSec

        val wristX = primary.x(HandLandmark.WRIST)
        val wristY = primary.y(HandLandmark.WRIST)
        val indexX = primary.x(HandLandmark.INDEX_TIP)
        val indexY = primary.y(HandLandmark.INDEX_TIP)

        // Target: index fingertip normally; wrist translation while a pinch is active.
        if (primary.pinching && mode != Mode.NONE) {
            tmp[0] = anchorCursorX + (wristX - anchorWristX)
            tmp[1] = anchorCursorY + (wristY - anchorWristY)
        } else {
            HandMetrics.cursorTarget(indexX, indexY, screenW, screenH, AppConfig.CURSOR_GAIN, tmp)
        }
        if (!cursorInitialized) {
            cursorInitialized = true
            cursorX = tmp[0]
            cursorY = tmp[1]
            cursorFx.reset()
            cursorFy.reset()
            cursorFx.filter(cursorX, tSec)
            cursorFy.filter(cursorY, tSec)
        } else {
            cursorX = cursorFx.filter(tmp[0], tSec)
            cursorY = cursorFy.filter(tmp[1], tSec)
        }
        cursorVisible = true
        pinching = primary.pinching
        pinchProgress = ((AppConfig.PINCH_OFF - primary.pinchRatio) /
            (AppConfig.PINCH_OFF - AppConfig.PINCH_ON)).coerceIn(0f, 1f)

        // ---- pinch lifecycle
        if (primary.pinching && !prevPinching) onPinchStart(wristX, wristY)
        if (primary.pinching) onPinchMove(wristX, wristY) else if (prevPinching) onPinchEnd()
        prevPinching = primary.pinching

        updateHover()

        // ---- fist = play / pause
        if (primary.fist && !primary.pinching) {
            fistHold += dt
            if (!fistFired && fistHold >= AppConfig.FIST_HOLD_SECONDS) {
                fistFired = true
                togglePlayPause(tSec)
            }
        } else {
            fistHold = 0f
            fistFired = false
        }

        // ---- two spread open palms = show / hide window
        if (hands.size >= 2 && hands[0].open && hands[1].open &&
            abs(hands[0].x(HandLandmark.INDEX_TIP) - hands[1].x(HandLandmark.INDEX_TIP)) > screenW * 0.30f
        ) {
            palmHold += dt
            if (!palmFired && palmHold >= AppConfig.TWO_PALM_HOLD_SECONDS) {
                palmFired = true
                toggleWindow(tSec)
            }
        } else {
            palmHold = 0f
            palmFired = false
        }
    }

    // ---------------------------------------------------------------- pinching

    private fun onPinchStart(wristX: Float, wristY: Float) {
        anchorCursorX = cursorX
        anchorCursorY = cursorY
        anchorWristX = wristX
        anchorWristY = wristY
        dragStarted = false
        downButton = YouTubeWindowView.BUTTON_NONE

        if (!window.windowContains(cursorX, cursorY)) {
            mode = Mode.NONE
            return
        }
        val button = window.buttonAt(cursorX, cursorY)
        if (button != YouTubeWindowView.BUTTON_NONE) {
            mode = Mode.BUTTON
            downButton = button
            window.setPressedButton(button)
            return
        }
        if (window.resizeHandleContains(cursorX, cursorY)) {
            mode = Mode.RESIZE
            startW = window.width
            startH = window.height
            startX = window.x
            startY = window.y
            return
        }
        if (window.titleBarContains(cursorX, cursorY)) {
            mode = Mode.MOVE
            startX = window.x
            startY = window.y
            return
        }
        mode = Mode.WEBVIEW
    }

    private fun onPinchMove(wristX: Float, wristY: Float) {
        val dx = wristX - anchorWristX
        val dy = wristY - anchorWristY
        when (mode) {
            Mode.MOVE -> {
                val minVisible = dp(130).toFloat()
                val nx = (startX + dx).coerceIn(-(window.width - minVisible), screenW - minVisible)
                val ny = (startY + dy).coerceIn(0f, screenH - dp(90).toFloat())
                window.x = nx
                window.y = ny
            }
            Mode.RESIZE -> {
                val minW = dp(AppConfig.WINDOW_MIN_WIDTH_DP)
                val minH = dp(AppConfig.WINDOW_MIN_HEIGHT_DP)
                val newW = (startW + dx).toInt().coerceIn(minW, screenW)
                val newH = (startH + dy).toInt().coerceIn(minH, screenH - window.y.toInt())
                if (newW != window.width || newH != window.height) {
                    val lp = window.layoutParams
                    lp.width = newW
                    lp.height = newH
                    window.layoutParams = lp
                }
            }
            Mode.BUTTON -> {
                val b = window.buttonAt(cursorX, cursorY)
                window.setPressedButton(if (b == downButton) downButton else YouTubeWindowView.BUTTON_NONE)
            }
            Mode.WEBVIEW -> {
                val mx = cursorX - anchorCursorX
                val my = cursorY - anchorCursorY
                if (!dragStarted) {
                    if (hypot(mx, my) > dp(AppConfig.DRAG_THRESHOLD_PX.toInt())) {
                        dragStarted = true
                        downTime = SystemClock.uptimeMillis()
                        window.dispatchTouch(anchorCursorX, anchorCursorY, MotionEvent.ACTION_DOWN, downTime)
                        window.dispatchTouch(cursorX, cursorY, MotionEvent.ACTION_MOVE, downTime)
                    }
                } else {
                    window.dispatchTouch(cursorX, cursorY, MotionEvent.ACTION_MOVE, downTime)
                }
            }
            Mode.NONE -> Unit
        }
    }

    private fun onPinchEnd() {
        when (mode) {
            Mode.WEBVIEW -> {
                if (dragStarted) {
                    window.dispatchTouch(cursorX, cursorY, MotionEvent.ACTION_UP, downTime)
                } else {
                    // Short pinch without movement = tap at the point where the pinch started.
                    val now = SystemClock.uptimeMillis()
                    window.dispatchTouch(anchorCursorX, anchorCursorY, MotionEvent.ACTION_DOWN, now)
                    window.dispatchTouch(anchorCursorX, anchorCursorY, MotionEvent.ACTION_UP, now)
                }
            }
            Mode.BUTTON -> {
                val b = window.buttonAt(cursorX, cursorY)
                if (b != YouTubeWindowView.BUTTON_NONE && b == downButton) window.clickButton(b)
                window.setPressedButton(YouTubeWindowView.BUTTON_NONE)
            }
            else -> Unit
        }
        mode = Mode.NONE
        dragStarted = false
        downButton = YouTubeWindowView.BUTTON_NONE
    }

    private fun abortPinch() {
        if (mode == Mode.WEBVIEW && dragStarted) {
            window.dispatchTouch(cursorX, cursorY, MotionEvent.ACTION_UP, downTime)
        }
        if (mode == Mode.BUTTON) window.setPressedButton(YouTubeWindowView.BUTTON_NONE)
        mode = Mode.NONE
        dragStarted = false
        downButton = YouTubeWindowView.BUTTON_NONE
    }

    // ------------------------------------------------------------------ hover

    private fun updateHover() {
        if (!cursorVisible || pinching || !window.windowContains(cursorX, cursorY)) {
            hoverKind = 0
            window.setHover(YouTubeWindowView.BUTTON_NONE, false)
            return
        }
        val button = window.buttonAt(cursorX, cursorY)
        hoverKind = when {
            button != YouTubeWindowView.BUTTON_NONE -> {
                window.setHover(button, false)
                2
            }
            window.resizeHandleContains(cursorX, cursorY) -> {
                window.setHover(YouTubeWindowView.BUTTON_NONE, true)
                3
            }
            window.titleBarContains(cursorX, cursorY) -> {
                window.setHover(YouTubeWindowView.BUTTON_NONE, false)
                2
            }
            else -> {
                window.setHover(YouTubeWindowView.BUTTON_NONE, false)
                1
            }
        }
    }

    // ---------------------------------------------------------------- actions

    private fun togglePlayPause(tSec: Float) {
        window.togglePlayPause { result ->
            val text = when (result) {
                "play" -> "▶  تشغيل"
                "pause" -> "⏸  إيقاف مؤقت"
                else -> "لا يوجد فيديو"
            }
            setMessage(text, tSec)
        }
    }

    private fun toggleWindow(tSec: Float) {
        if (window.visibility == View.VISIBLE) {
            abortPinch()
            window.visibility = View.GONE
            setMessage("أُخفيت النافذة — افتح كفّيك معاً لإظهارها", tSec)
        } else {
            window.visibility = View.VISIBLE
            setMessage("ظهرت النافذة", tSec)
        }
    }

    private fun setMessage(text: String, tSec: Float) {
        message = text
        messageUntil = tSec + 1.8f
    }

    private fun dp(v: Int): Int = (v * density + 0.5f).toInt()

    private val density: Float = window.resources.displayMetrics.density
}
