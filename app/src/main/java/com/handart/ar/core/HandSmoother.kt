package com.handart.ar.core

import com.handart.ar.tracking.HandFrame
import com.handart.ar.tracking.HandLandmark
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure gesture primitives on a 21-point hand skeleton expressed in **screen pixels**.
 * Kept free of Android imports so the thresholds can be unit-tested on the JVM.
 */
object HandMetrics {

    fun dist(p: FloatArray, a: Int, b: Int): Float {
        val dx = p[a * 2] - p[b * 2]
        val dy = p[a * 2 + 1] - p[b * 2 + 1]
        return sqrt(dx * dx + dy * dy)
    }

    /** Distance thumb-tip <-> index-tip divided by the palm size (wrist -> middle MCP). */
    fun pinchRatio(p: FloatArray): Float {
        val palm = dist(p, HandLandmark.WRIST, HandLandmark.MIDDLE_MCP)
        if (palm < 1e-3f) return 10f
        return dist(p, HandLandmark.THUMB_TIP, HandLandmark.INDEX_TIP) / palm
    }

    /** A finger is folded when its tip is no farther from the wrist than its middle joint. */
    fun isFingerFolded(p: FloatArray, tip: Int, pip: Int): Boolean {
        val wrist = HandLandmark.WRIST
        return dist(p, tip, wrist) < dist(p, pip, wrist) * 1.12f
    }

    fun isFist(p: FloatArray): Boolean =
        isFingerFolded(p, HandLandmark.INDEX_TIP, HandLandmark.INDEX_PIP) &&
            isFingerFolded(p, HandLandmark.MIDDLE_TIP, HandLandmark.MIDDLE_PIP) &&
            isFingerFolded(p, HandLandmark.RING_TIP, HandLandmark.RING_PIP) &&
            isFingerFolded(p, HandLandmark.PINKY_TIP, HandLandmark.PINKY_PIP)

    fun isOpen(p: FloatArray, pinchRatio: Float): Boolean {
        if (pinchRatio < 0.85f) return false
        val wrist = HandLandmark.WRIST
        return dist(p, HandLandmark.INDEX_TIP, wrist) > dist(p, HandLandmark.INDEX_PIP, wrist) * 1.25f &&
            dist(p, HandLandmark.MIDDLE_TIP, wrist) > dist(p, HandLandmark.MIDDLE_PIP, wrist) * 1.25f &&
            dist(p, HandLandmark.RING_TIP, wrist) > dist(p, HandLandmark.RING_PIP, wrist) * 1.25f &&
            dist(p, HandLandmark.PINKY_TIP, wrist) > dist(p, HandLandmark.PINKY_PIP, wrist) * 1.25f
    }

    /**
     * Maps an index-tip position (px) to the virtual cursor: the hand's movement around the
     * screen centre is amplified by [gain] and clamped to the screen with a small margin.
     */
    fun cursorTarget(x: Float, y: Float, w: Int, h: Int, gain: Float, out: FloatArray) {
        val cx = w * 0.5f
        val cy = h * 0.5f
        val marginX = 6f
        val marginY = 6f
        out[0] = (cx + (x - cx) * gain).coerceIn(marginX, max(marginX, w - marginX))
        out[1] = (cy + (y - cy) * gain).coerceIn(marginY, max(marginY, h - marginY))
    }
}

/**
 * Converts normalized landmarks from the upright camera image to screen pixels, applying the
 * same center-crop ("cover") the preview uses. Pure function, shared with the unit tests.
 */
object ScreenMap {
    fun imageToScreen(u: Float, v: Float, w: Int, h: Int, contentAspect: Float, out: FloatArray) {
        val screenAspect = w.toFloat() / max(1, h).toFloat()
        val content = if (contentAspect > 0.01f) contentAspect else screenAspect
        val fx = min(1f, screenAspect / content)
        val fy = min(1f, content / screenAspect)
        out[0] = (0.5f + (u - 0.5f) / fx) * w
        out[1] = (0.5f + (v - 0.5f) / fy) * h
    }
}

/** One hand after smoothing, in screen pixels. */
class SmoothedHand(
    val slot: Int,
    val points: FloatArray,
    val pinchRatio: Float,
    val pinching: Boolean,
    val fist: Boolean,
    val open: Boolean
) {
    fun x(i: Int): Float = points[i * 2]
    fun y(i: Int): Float = points[i * 2 + 1]
}

/**
 * Turns raw [HandFrame]s (30 Hz) into smoothly animated skeleton points for every display
 * frame. Each landmark coordinate has its own [OneEuroFilter]; pinch state has hysteresis
 * plus a short stability window. Missing hands are dropped immediately and their filters are
 * reset after [AppConfig.HAND_LOST_SECONDS] so a re-entering hand never glides from its old
 * position.
 */
class HandSmoother {

    private val fx = Array(2) { Array(HandLandmark.COUNT) { OneEuroFilter(AppConfig.SKELETON_MIN_CUTOFF, AppConfig.SKELETON_BETA) } }
    private val fy = Array(2) { Array(HandLandmark.COUNT) { OneEuroFilter(AppConfig.SKELETON_MIN_CUTOFF, AppConfig.SKELETON_BETA) } }
    private val lastSeen = FloatArray(2) { -100f }
    private val pinchState = BooleanArray(2)
    private val pinchPending = IntArray(2)

    /** Forgets every hand (camera paused, scene reset). */
    fun reset() {
        for (s in 0..1) {
            lastSeen[s] = -100f
            pinchState[s] = false
            pinchPending[s] = 0
            for (j in 0 until HandLandmark.COUNT) {
                fx[s][j].reset()
                fy[s][j].reset()
            }
        }
    }

    fun update(frame: HandFrame?, tSec: Float, w: Int, h: Int): List<SmoothedHand> {
        if (frame == null || frame.hands.isEmpty() || w <= 0 || h <= 0) return emptyList()
        val out = ArrayList<SmoothedHand>(frame.hands.size)
        val tmp = FloatArray(2)

        for (hand in frame.hands) {
            val s = hand.slot.coerceIn(0, 1)
            if (tSec - lastSeen[s] > AppConfig.HAND_LOST_SECONDS) {
                for (j in 0 until HandLandmark.COUNT) {
                    fx[s][j].reset()
                    fy[s][j].reset()
                }
                pinchState[s] = false
                pinchPending[s] = 0
            }
            lastSeen[s] = tSec

            val pts = FloatArray(HandLandmark.COUNT * 2)
            for (j in 0 until HandLandmark.COUNT) {
                ScreenMap.imageToScreen(
                    hand.landmarks[j * 3], hand.landmarks[j * 3 + 1],
                    w, h, frame.imageAspect, tmp
                )
                pts[j * 2] = fx[s][j].filter(tmp[0], tSec)
                pts[j * 2 + 1] = fy[s][j].filter(tmp[1], tSec)
            }

            val ratio = HandMetrics.pinchRatio(pts)
            val raw = if (pinchState[s]) ratio < AppConfig.PINCH_OFF else ratio < AppConfig.PINCH_ON
            if (raw != pinchState[s]) {
                pinchPending[s]++
                if (pinchPending[s] >= AppConfig.PINCH_STABLE_FRAMES) {
                    pinchState[s] = raw
                    pinchPending[s] = 0
                }
            } else {
                pinchPending[s] = 0
            }

            out.add(
                SmoothedHand(
                    slot = s,
                    points = pts,
                    pinchRatio = ratio,
                    pinching = pinchState[s],
                    fist = HandMetrics.isFist(pts),
                    open = HandMetrics.isOpen(pts, ratio)
                )
            )
        }
        return out
    }

    /** True when a hand of this slot was seen recently enough to still be on screen. */
    fun isAlive(slot: Int, tSec: Float): Boolean = abs(tSec - lastSeen[slot]) <= AppConfig.HAND_LOST_SECONDS
}
