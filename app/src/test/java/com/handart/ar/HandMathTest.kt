package com.handart.ar

import com.handart.ar.core.AppConfig
import com.handart.ar.core.HandMetrics
import com.handart.ar.core.HandSmoother
import com.handart.ar.core.OneEuroFilter
import com.handart.ar.core.ScreenMap
import com.handart.ar.tracking.HandFrame
import com.handart.ar.tracking.HandLandmark
import com.handart.ar.tracking.HandObservation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM tests for the smoothing and gesture primitives (no Android, no device). */
class HandMathTest {

    // ------------------------------------------------------------------ filter

    @Test
    fun oneEuro_firstSamplePassesThrough_andRestIsSmoothed() {
        val f = OneEuroFilter(1.0f, 0.01f)
        assertEquals(100f, f.filter(100f, 0f), 1e-4f)
        // A jump to 200 should be followed only partially in a single 16 ms step.
        val first = f.filter(200f, 0.016f)
        assertTrue("must move toward the new value", first > 100f)
        assertTrue("must not jump instantly", first < 200f)
        // After enough time at rest it converges.
        var t = 0.016f
        var v = first
        repeat(120) {
            t += 0.016f
            v = f.filter(200f, t)
        }
        assertEquals(200f, v, 0.5f)
    }

    @Test
    fun oneEuro_resetForgetsHistory() {
        val f = OneEuroFilter(1.0f, 0.01f)
        f.filter(10f, 0f)
        f.filter(10f, 0.016f)
        f.reset()
        assertEquals(500f, f.filter(500f, 0.032f), 1e-4f)
    }

    @Test
    fun oneEuro_steadySignalIsNotAmplified() {
        val f = OneEuroFilter(1.5f, 0.02f)
        var t = 0f
        var v = 0f
        repeat(200) {
            v = f.filter(42f, t)
            t += 0.016f
        }
        assertEquals(42f, v, 1e-3f)
    }

    // --------------------------------------------------------------- metrics

    @Test
    fun pinchRatio_isDistanceBetweenThumbAndIndexOverPalm() {
        val p = FloatArray(HandLandmark.COUNT * 2)
        p[HandLandmark.WRIST * 2] = 100f
        p[HandLandmark.WRIST * 2 + 1] = 300f
        p[HandLandmark.MIDDLE_MCP * 2] = 100f
        p[HandLandmark.MIDDLE_MCP * 2 + 1] = 100f // palm = 200
        p[HandLandmark.THUMB_TIP * 2] = 100f
        p[HandLandmark.THUMB_TIP * 2 + 1] = 150f
        p[HandLandmark.INDEX_TIP * 2] = 160f
        p[HandLandmark.INDEX_TIP * 2 + 1] = 150f // 60 apart
        assertEquals(0.3f, HandMetrics.pinchRatio(p), 1e-4f)
    }

    @Test
    fun fist_andOpen_detectTheFourFingers() {
        val folded = skeleton(tipOffset = 15f, pipOffset = 60f) // tips near wrist, pips far
        assertTrue(HandMetrics.isFist(folded))
        val open = skeleton(tipOffset = -120f, pipOffset = -40f) // tips far from wrist
        assertFalse(HandMetrics.isFist(open))
    }

    @Test
    fun cursorTarget_appliesGainAroundCentre_andClampsToScreen() {
        val out = FloatArray(2)
        // centre stays centre
        HandMetrics.cursorTarget(500f, 1000f, 1000, 2000, 1.5f, out)
        assertEquals(500f, out[0], 1e-3f)
        assertEquals(1000f, out[1], 1e-3f)
        // 100 px right of centre with gain 1.5 -> 150 px right
        HandMetrics.cursorTarget(600f, 1000f, 1000, 2000, 1.5f, out)
        assertEquals(650f, out[0], 1e-3f)
        // far outside is clamped inside the screen
        HandMetrics.cursorTarget(2000f, -500f, 1000, 2000, 2f, out)
        assertTrue(out[0] <= 1000f - 6f)
        assertTrue(out[1] >= 6f)
    }

    @Test
    fun screenMap_centerCropMatchesCoverScaling() {
        val out = FloatArray(2)
        // 4:3 portrait content (0.75) on a 9:16 screen (0.5625): horizontal crop by 0.75.
        ScreenMap.imageToScreen(0.5f, 0.5f, 1080, 1920, 0.75f, out)
        assertEquals(540f, out[0], 1e-2f)
        assertEquals(960f, out[1], 1e-2f)
        // image x=0.25 is 0.5 - 0.25/0.75 = 1/6 of the screen width
        ScreenMap.imageToScreen(0.25f, 0.5f, 1080, 1920, 0.75f, out)
        assertEquals(180f, out[0], 1e-1f)
        // when the aspect matches (shared view port), mapping is the identity
        ScreenMap.imageToScreen(0.25f, 0.75f, 1080, 1920, 1080f / 1920f, out)
        assertEquals(270f, out[0], 1e-1f)
        assertEquals(1440f, out[1], 1e-1f)
    }

    /**
     * Builds a synthetic hand: wrist at y=300, middle MCP at y=100 (palm 200 px). Fingers are
     * vertical above the wrist: PIP at y = wristY - pipOffset, TIP at y = wristY - tipOffset.
     * Negative offsets place the joint above the wrist (extended), positive below it (folded).
     */
    private fun skeleton(tipOffset: Float, pipOffset: Float): FloatArray {
        val p = FloatArray(HandLandmark.COUNT * 2)
        val wristY = 300f
        p[HandLandmark.WRIST * 2] = 100f
        p[HandLandmark.WRIST * 2 + 1] = wristY
        p[HandLandmark.MIDDLE_MCP * 2] = 100f
        p[HandLandmark.MIDDLE_MCP * 2 + 1] = 100f
        val fingers = arrayOf(
            intArrayOf(HandLandmark.INDEX_PIP, HandLandmark.INDEX_TIP),
            intArrayOf(HandLandmark.MIDDLE_PIP, HandLandmark.MIDDLE_TIP),
            intArrayOf(HandLandmark.RING_PIP, HandLandmark.RING_TIP),
            intArrayOf(HandLandmark.PINKY_PIP, HandLandmark.PINKY_TIP)
        )
        for (f in fingers) {
            p[f[0] * 2] = 100f
            p[f[0] * 2 + 1] = wristY - pipOffset
            p[f[1] * 2] = 100f
            p[f[1] * 2 + 1] = wristY - tipOffset
        }
        // thumb tip far to the left so isOpen's pinchRatio check passes for the open pose
        p[HandLandmark.THUMB_TIP * 2] = 0f
        p[HandLandmark.THUMB_TIP * 2 + 1] = 100f
        return p
    }
}

/** Tests for the display-rate smoother: screen mapping, pinch hysteresis and stability. */
class HandSmootherTest {

    @Test
    fun landmarks_areMappedToScreenPixels_andSmoothingConverges() {
        val smoother = HandSmoother()
        var t = 0f
        var hands = emptyList<com.handart.ar.core.SmoothedHand>()
        repeat(60) {
            hands = smoother.update(frame(0.5f), t, 1000, 1000)
            t += 0.016f
        }
        assertEquals(1, hands.size)
        // wrist at image (0.5, 0.8) -> screen (500, 800) with matching aspect
        assertEquals(500f, hands[0].x(HandLandmark.WRIST), 0.5f)
        assertEquals(800f, hands[0].y(HandLandmark.WRIST), 0.5f)
        // index tip at (0.5, 0.7) -> (500, 700)
        assertEquals(700f, hands[0].y(HandLandmark.INDEX_TIP), 0.5f)
    }

    @Test
    fun pinch_hasHysteresisAndStability() {
        val smoother = HandSmoother()
        var t = 0f
        fun step(ratio: Float): Boolean {
            var pinching = false
            // 8 display frames (~130 ms): the filter needs a few frames to follow a jump and
            // the pinch must then hold for PINCH_STABLE_FRAMES.
            repeat(8) {
                pinching = smoother.update(frame(ratio), t, 1000, 1000)[0].pinching
                t += 0.016f
            }
            return pinching
        }
        // 0.5 is between the thresholds: not a pinch to start with.
        assertFalse(step(0.5f))
        // 0.40 < PINCH_ON -> starts (after the stability window).
        assertTrue(step(0.40f))
        // 0.55 is above PINCH_ON but below PINCH_OFF -> must stay pinched.
        assertTrue(step(0.55f))
        // 0.70 > PINCH_OFF -> ends.
        assertFalse(step(0.70f))
    }

    @Test
    fun missingHand_dropsSkeleton_andResetsAfterTimeout() {
        val smoother = HandSmoother()
        var t = 0f
        repeat(30) {
            smoother.update(frame(0.5f), t, 1000, 1000)
            t += 0.016f
        }
        assertEquals(0, smoother.update(null, t, 1000, 1000).size)
        assertEquals(0, smoother.update(HandFrame(emptyList(), 0, 1), t + 0.016f, 1000, 1000).size)
        // After the timeout a hand appearing elsewhere starts fresh (no glide from old spot).
        t += AppConfig.HAND_LOST_SECONDS + 0.1f
        val hands = smoother.update(frame(0.5f, dx = 0.2f), t, 1000, 1000)
        assertEquals(1, hands.size)
        assertEquals(700f, hands[0].x(HandLandmark.WRIST), 1f)
    }

    /**
     * Hand with wrist at (0.5,0.8), middle MCP at (0.5,0.6) -> palm 200 px on a 1000x1000
     * screen. Thumb and index tips are placed so that distance/palm == [ratio].
     */
    private fun frame(ratio: Float, dx: Float = 0f): HandFrame {
        val lm = FloatArray(HandLandmark.COUNT * 3)
        fun put(i: Int, x: Float, y: Float) {
            lm[i * 3] = x
            lm[i * 3 + 1] = y
        }
        put(HandLandmark.WRIST, 0.5f + dx, 0.8f)
        put(HandLandmark.MIDDLE_MCP, 0.5f + dx, 0.6f)
        val half = ratio * 0.1f // 200 px * ratio / 2, in normalized units
        put(HandLandmark.THUMB_TIP, 0.5f + dx - half, 0.7f)
        put(HandLandmark.INDEX_TIP, 0.5f + dx + half, 0.7f)
        // remaining points: a vertical open hand (only used by fist/open checks)
        put(HandLandmark.INDEX_PIP, 0.5f + dx, 0.65f)
        put(HandLandmark.MIDDLE_PIP, 0.5f + dx, 0.55f)
        put(HandLandmark.RING_PIP, 0.5f + dx, 0.56f)
        put(HandLandmark.PINKY_PIP, 0.5f + dx, 0.58f)
        put(HandLandmark.RING_TIP, 0.5f + dx, 0.4f)
        put(HandLandmark.PINKY_TIP, 0.5f + dx, 0.45f)
        return HandFrame(listOf(HandObservation(1, lm, "Right", 0.99f)), 0, 1, 1.0f)
    }
}
