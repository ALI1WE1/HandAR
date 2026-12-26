package com.handart.ar.core

import kotlin.math.tan

/**
 * Bridges the three coordinate systems used by HandAR:
 *
 *  1. **Image space** – normalized [0..1] landmarks from MediaPipe (x right, y down),
 *     relative to the upright camera frame.
 *  2. **Screen space** – normalized [0..1] coordinates of the GL viewport. The camera
 *     preview is center-cropped ("cover") to fill the screen, so image and screen space
 *     differ by a crop factor that is applied here. Both the GL background quad and the
 *     HUD use this mapping, keeping the fingertip cursor glued to the real finger.
 *  3. **World space** – right-handed 3D space with the camera at the origin looking down -Z,
 *     +Y up and +X right. One unit is roughly one meter in front of the phone.
 */
class ViewMapper {

    var screenAspect: Float = 0.5625f
        private set

    /** Aspect (width / height) of the upright camera image. */
    var contentAspect: Float = 0.75f
        private set

    var fovYDeg: Float = AppConfig.FOV_Y_DEG
        private set

    val tanHalfFov: Float
        get() = tan(Math.toRadians(fovYDeg.toDouble()) * 0.5).toFloat()

    private var visibleFractionX = 1f
    private var visibleFractionY = 1f

    /** Must be called whenever the viewport size or the camera aspect changes. */
    fun update(screenW: Int, screenH: Int, contentAspect: Float) {
        if (screenW <= 0 || screenH <= 0) return
        screenAspect = screenW.toFloat() / screenH.toFloat()
        this.contentAspect = if (contentAspect > 0.01f) contentAspect else 0.75f
        visibleFractionX = minOf(1f, screenAspect / this.contentAspect)
        visibleFractionY = minOf(1f, this.contentAspect / screenAspect)
    }

    /** Image normalized coords -> screen normalized coords. */
    fun imageToScreen(u: Float, v: Float, out: FloatArray) {
        out[0] = 0.5f + (u - 0.5f) / visibleFractionX
        out[1] = 0.5f + (v - 0.5f) / visibleFractionY
    }

    /** Screen point (normalized) -> world point on the plane `z = -depth`. */
    fun screenToWorld(su: Float, sv: Float, depth: Float, out: Vec3) {
        val halfH = depth * tanHalfFov
        val halfW = halfH * screenAspect
        out.x = (su * 2f - 1f) * halfW
        out.y = (1f - sv * 2f) * halfH
        out.z = -depth
    }

    /**
     * Projects a world point to screen space.
     * out[0] = u, out[1] = v, out[2] = depth (negative if behind the camera).
     */
    fun project(p: Vec3, out: FloatArray) {
        val d = -p.z
        if (d < 0.05f) {
            out[0] = 0f; out[1] = 0f; out[2] = -1f
            return
        }
        val halfH = d * tanHalfFov
        val halfW = halfH * screenAspect
        out[0] = (p.x / halfW + 1f) * 0.5f
        out[1] = (1f - p.y / halfH) * 0.5f
        out[2] = d
    }

    /**
     * Screen-space radius (in height-normalized units) of a sphere with the given
     * half extent located at [depth].
     */
    fun normalizedRadius(halfExtent: Float, depth: Float): Float =
        halfExtent / (2f * depth * tanHalfFov)

    /** Estimates hand distance from the apparent wrist->middle-MCP span (height-normalized). */
    fun depthFromHandSpan(span: Float): Float {
        if (span < 1e-4f) return AppConfig.HAND_DEPTH_MAX
        val d = AppConfig.HAND_SPAN_METERS / (2f * span * tanHalfFov)
        return d.coerceIn(AppConfig.HAND_DEPTH_MIN, AppConfig.HAND_DEPTH_MAX)
    }
}
