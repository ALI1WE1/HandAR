package com.handart.ar.core

import kotlin.math.PI
import kotlin.math.abs

/**
 * One-Euro filter (Casiez et al. 2012) for a single scalar signal.
 *
 * It adapts its cutoff to the speed of the signal: slow motion is smoothed strongly (no
 * jitter while the hand rests), fast motion is followed almost without lag. The app runs one
 * filter per landmark coordinate and one for the virtual cursor, all stepped at display
 * refresh rate.
 */
class OneEuroFilter(
    private val minCutoff: Float,
    private val beta: Float,
    private val dCutoff: Float = AppConfig.FILTER_D_CUTOFF
) {
    private var initialized = false
    private var xPrev = 0f
    private var dxPrev = 0f
    private var tPrev = 0f

    /** Forgets the history so the next sample becomes the new origin. */
    fun reset() {
        initialized = false
    }

    fun filter(x: Float, tSec: Float): Float {
        if (!initialized) {
            initialized = true
            xPrev = x
            dxPrev = 0f
            tPrev = tSec
            return x
        }
        val dt = (tSec - tPrev).coerceIn(1e-3f, 0.1f)
        val dx = (x - xPrev) / dt
        val edx = lowPass(dx, dxPrev, alpha(dCutoff, dt))
        val cutoff = minCutoff + beta * abs(edx)
        val out = lowPass(x, xPrev, alpha(cutoff, dt))
        xPrev = out
        dxPrev = edx
        tPrev = tSec
        return out
    }

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cutoff)
        return 1f / (1f + tau / dt)
    }

    private fun lowPass(value: Float, prev: Float, a: Float): Float = prev + a * (value - prev)
}
