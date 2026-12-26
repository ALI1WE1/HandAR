package com.handart.ar.core

import kotlin.math.abs
import kotlin.math.tan

/**
 * Snapshot of the AR camera for one frame, in **world space**.
 *
 * ARCore supplies a view matrix (world -> camera) and a projection matrix (camera -> clip)
 * for the current display geometry. Everything that places or picks objects goes through
 * this class, so the scene logic is independent of ARCore and can be unit-tested with a
 * synthetic pose.
 *
 * Conventions (identical to ARCore):
 *  - right-handed, +Y up, world units are meters,
 *  - the camera looks down its local -Z, +X is right, +Y is up,
 *  - [view] and [projection] are column-major 4x4 matrices (OpenGL layout),
 *  - screen coordinates are normalized to [0..1], (0,0) = top-left of the GL viewport.
 *
 * A default (identity) camera reproduces the old "camera at the origin" projection, which
 * keeps the math backwards compatible with the pre-ARCore behaviour and the unit tests.
 */
class WorldCamera {

    val view = FloatArray(16)
    val projection = FloatArray(16)
    val viewProjection = FloatArray(16)

    var screenW = 1000
        private set
    var screenH = 1000
        private set
    var screenAspect = 1f
        private set

    /** False while ARCore is still initialising / has lost tracking. */
    var tracking = true

    /** Camera position in world space (meters). */
    val position = Vec3()

    /** Camera axes in world space. */
    val right = Vec3()
    val up = Vec3()
    val back = Vec3()
    val forward = Vec3()

    /** Camera orientation (camera space -> world space). */
    val orientation = Quat.identity()

    private val rot3 = FloatArray(9)

    init {
        setDefault(0.45f, AppConfig.FOV_Y_DEG)
    }

    fun setViewport(w: Int, h: Int) {
        screenW = if (w > 0) w else 1
        screenH = if (h > 0) h else 1
        screenAspect = screenW.toFloat() / screenH.toFloat()
    }

    /**
     * Camera at the world origin looking down -Z with a symmetric pinhole projection.
     * Used as the neutral state before ARCore delivers its first frame, and by unit tests.
     */
    fun setDefault(aspect: Float, fovYDeg: Float) {
        val a = if (aspect > 0.01f) aspect else 1f
        identity(view)
        perspective(projection, fovYDeg, a, 0.05f, 80f)
        screenW = 1000
        screenH = (1000f / a).toInt().coerceAtLeast(1)
        screenAspect = a
        refresh()
    }

    /** Recomputes the derived camera basis from [view] / [projection]. Call after updating them. */
    fun refresh() {
        // view = [R^T | t]: the rows of the view rotation are the camera axes in world space.
        // Matrices are column-major, so row 0 lives at indices 0, 4, 8.
        right.set(view[0], view[4], view[8])
        up.set(view[1], view[5], view[9])
        back.set(view[2], view[6], view[10])
        forward.set(-back.x, -back.y, -back.z)

        // camera centre = -R * t with R = V^T: each component is a column of V dotted with t.
        val tx = view[12]
        val ty = view[13]
        val tz = view[14]
        position.set(
            -(view[0] * tx + view[1] * ty + view[2] * tz),
            -(view[4] * tx + view[5] * ty + view[6] * tz),
            -(view[8] * tx + view[9] * ty + view[10] * tz)
        )

        // R (camera -> world) has the camera axes as columns.
        rot3[0] = right.x; rot3[1] = right.y; rot3[2] = right.z
        rot3[3] = up.x; rot3[4] = up.y; rot3[5] = up.z
        rot3[6] = back.x; rot3[7] = back.y; rot3[8] = back.z
        orientation.set(Quat.fromRotationMatrix(rot3))

        mul4(viewProjection, projection, view)
    }

    /**
     * Ray through screen point (u,v). [outDir] is normalized; [outOrigin] is the camera position.
     */
    fun screenToRay(u: Float, v: Float, outOrigin: Vec3, outDir: Vec3) {
        outOrigin.set(position)
        rayDir(u, v, outDir)
        outDir.normalize()
    }

    /**
     * World point on the ray through (u,v) at [depth] meters along the camera forward axis.
     * This is the AR counterpart of the old "screen point at depth" helper.
     */
    fun rayPoint(u: Float, v: Float, depth: Float, out: Vec3) {
        val nx = u * 2f - 1f
        val ny = 1f - v * 2f
        val dx = (nx - projection[8]) / projection[0]
        val dy = (ny - projection[9]) / projection[5]
        out.set(
            position.x + (right.x * dx + up.x * dy - back.x) * depth,
            position.y + (right.y * dx + up.y * dy - back.y) * depth,
            position.z + (right.z * dx + up.z * dy - back.z) * depth
        )
    }

    /**
     * Projects a world point to screen space.
     * out[0] = u, out[1] = v, out[2] = distance along the camera forward axis (meters).
     * Returns false (and out[2] = -1) when the point is behind the camera.
     */
    fun project(p: Vec3, out: FloatArray): Boolean {
        val vx = view[0] * p.x + view[4] * p.y + view[8] * p.z + view[12]
        val vy = view[1] * p.x + view[5] * p.y + view[9] * p.z + view[13]
        val vz = view[2] * p.x + view[6] * p.y + view[10] * p.z + view[14]
        val depth = -vz
        if (depth < 0.02f) {
            out[0] = 0f; out[1] = 0f; out[2] = -1f
            return false
        }
        val cx = projection[0] * vx + projection[4] * vy + projection[8] * vz + projection[12]
        val cy = projection[1] * vx + projection[5] * vy + projection[9] * vz + projection[13]
        val cw = projection[3] * vx + projection[7] * vy + projection[11] * vz + projection[15]
        if (abs(cw) < 1e-6f) {
            out[0] = 0f; out[1] = 0f; out[2] = -1f
            return false
        }
        out[0] = (cx / cw + 1f) * 0.5f
        out[1] = (1f - cy / cw) * 0.5f
        out[2] = depth
        return true
    }

    /**
     * Screen-space radius (height-normalized units) of a sphere with [half] radius located
     * at [depth] along the camera forward axis. Uses the projection matrix so it stays
     * correct for any field of view / principal point ARCore reports.
     */
    fun normalizedRadius(half: Float, depth: Float): Float =
        half * projection[5] / (2f * depth)

    /**
     * Intersects the screen ray through (u,v) with the plane (point, normal).
     * Returns false when the ray is parallel to the plane or hits it behind the camera.
     */
    fun rayPlaneHit(u: Float, v: Float, planePoint: Vec3, planeNormal: Vec3, out: Vec3): Boolean {
        val nx = u * 2f - 1f
        val ny = 1f - v * 2f
        val dx = (nx - projection[8]) / projection[0]
        val dy = (ny - projection[9]) / projection[5]
        val rx = right.x * dx + up.x * dy - back.x
        val ry = right.y * dx + up.y * dy - back.y
        val rz = right.z * dx + up.z * dy - back.z
        val denom = rx * planeNormal.x + ry * planeNormal.y + rz * planeNormal.z
        if (abs(denom) < 1e-4f) return false
        val t = ((planePoint.x - position.x) * planeNormal.x +
            (planePoint.y - position.y) * planeNormal.y +
            (planePoint.z - position.z) * planeNormal.z) / denom
        if (t <= 0f) return false
        out.set(position.x + rx * t, position.y + ry * t, position.z + rz * t)
        return true
    }

    /** Distance of [p] along the camera forward axis (negative = behind the camera). */
    fun forwardDistance(p: Vec3): Float =
        (p.x - position.x) * forward.x + (p.y - position.y) * forward.y + (p.z - position.z) * forward.z

    private fun rayDir(u: Float, v: Float, out: Vec3) {
        val nx = u * 2f - 1f
        val ny = 1f - v * 2f
        val dx = (nx - projection[8]) / projection[0]
        val dy = (ny - projection[9]) / projection[5]
        out.set(
            right.x * dx + up.x * dy - back.x,
            right.y * dx + up.y * dy - back.y,
            right.z * dx + up.z * dy - back.z
        )
    }

    companion object {
        fun identity(m: FloatArray) {
            for (i in 0 until 16) m[i] = 0f
            m[0] = 1f; m[5] = 1f; m[10] = 1f; m[15] = 1f
        }

        /** Standard OpenGL perspective matrix (column-major), depth in [-1, 1]. */
        fun perspective(out: FloatArray, fovYDeg: Float, aspect: Float, near: Float, far: Float) {
            val f = 1f / tan(Math.toRadians(fovYDeg.toDouble()) * 0.5).toFloat()
            for (i in 0 until 16) out[i] = 0f
            out[0] = f / aspect
            out[5] = f
            out[10] = (far + near) / (near - far)
            out[11] = -1f
            out[14] = (2f * far * near) / (near - far)
        }

        /** out = a * b for column-major 4x4 matrices. */
        fun mul4(out: FloatArray, a: FloatArray, b: FloatArray) {
            for (c in 0 until 4) {
                val b0 = b[c * 4]
                val b1 = b[c * 4 + 1]
                val b2 = b[c * 4 + 2]
                val b3 = b[c * 4 + 3]
                for (r in 0 until 4) {
                    out[c * 4 + r] = a[r] * b0 + a[4 + r] * b1 + a[8 + r] * b2 + a[12 + r] * b3
                }
            }
        }
    }
}
