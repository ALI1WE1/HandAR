package com.handart.ar.core

/**
 * Pure 2D math that maps MediaPipe landmarks (upright, rotated image) to the screen.
 *
 * ARCore delivers camera frames in sensor orientation (landscape buffer on a portrait
 * phone). MediaPipe is told to rotate the image by [rotationDegrees] clockwise before
 * inference, so its output landmarks are in the *upright* image. To put a fingertip on
 * the screen we:
 *
 *  1. undo the rotation -> raw camera-image normalized coordinates,
 *  2. apply the affine ARCore gave us for IMAGE_NORMALIZED -> VIEW_NORMALIZED
 *     (this is the exact same transform the AR background renderer uses, so the cursor
 *     stays glued to the real finger on every device, including center-cropping).
 *
 * Kept free of Android imports so it can be unit-tested on the JVM.
 */
object HandScreenMapper {

    /**
     * Affine coefficients computed from three points: [affine] = (a0, a1, a2, b0, b1, b2) with
     *   u = a0 + a1 * x + a2 * y
     *   v = b0 + b1 * x + b2 * y
     * where (x, y) are raw image-normalized coordinates.
     */
    fun map(uprightU: Float, uprightV: Float, rotationDegrees: Int, affine: FloatArray, out: FloatArray) {
        val xr: Float
        val yr: Float
        when (((rotationDegrees % 360) + 360) % 360) {
            90 -> { xr = uprightV; yr = 1f - uprightU }
            180 -> { xr = 1f - uprightU; yr = 1f - uprightV }
            270 -> { xr = 1f - uprightV; yr = uprightU }
            else -> { xr = uprightU; yr = uprightV }
        }
        out[0] = affine[0] + affine[1] * xr + affine[2] * yr
        out[1] = affine[3] + affine[4] * xr + affine[5] * yr
    }

    /** Aspect (width / height) of the upright image after a clockwise rotation by [rotationDegrees]. */
    fun uprightAspect(rawWidth: Int, rawHeight: Int, rotationDegrees: Int): Float {
        val r = ((rotationDegrees % 360) + 360) % 360
        return if (r == 90 || r == 270) {
            rawHeight.toFloat() / rawWidth.toFloat()
        } else {
            rawWidth.toFloat() / rawHeight.toFloat()
        }
    }

    /**
     * Builds the affine from three raw-image-normalized points and their view-normalized
     * images: p0=(0,0), p1=(1,0), p2=(0,1) -> q0, q1, q2.
     */
    fun affineFromPoints(q0x: Float, q0y: Float, q1x: Float, q1y: Float, q2x: Float, q2y: Float): FloatArray =
        floatArrayOf(q0x, q1x - q0x, q2x - q0x, q0y, q1y - q0y, q2y - q0y)
}
