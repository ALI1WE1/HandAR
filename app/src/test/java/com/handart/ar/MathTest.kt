package com.handart.ar

import com.handart.ar.core.Quat
import com.handart.ar.core.Vec3
import com.handart.ar.core.ViewMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MathTest {

    @Test
    fun screenWorldRoundTrip_matchesProjection() {
        val mapper = ViewMapper()
        mapper.update(1080, 2400, 0.75f)

        val world = Vec3()
        val screen = FloatArray(3)
        for (su in floatArrayOf(0.2f, 0.5f, 0.83f)) {
            for (sv in floatArrayOf(0.15f, 0.5f, 0.9f)) {
                mapper.screenToWorld(su, sv, 1.3f, world)
                assertEquals(-1.3f, world.z, 1e-4f)
                mapper.project(world, screen)
                assertEquals(su, screen[0], 1e-4f)
                assertEquals(sv, screen[1], 1e-4f)
                assertEquals(1.3f, screen[2], 1e-4f)
            }
        }
    }

    @Test
    fun normalizedRadius_isHalfOfProjectedExtent() {
        val mapper = ViewMapper()
        mapper.update(1080, 2400, 0.75f)
        val depth = 1.15f
        val half = 0.12f
        val r = mapper.normalizedRadius(half, depth)
        // A point one radius above the centre should project one radius above sv = 0.5
        val top = Vec3(0f, half, -depth)
        val out = FloatArray(3)
        mapper.project(top, out)
        assertEquals(0.5f - r, out[1], 1e-4f)
    }

    @Test
    fun imageToScreen_appliesCenterCropForPortraitPhone() {
        val mapper = ViewMapper()
        // 1080x2400 screen (0.45) showing 3:4 portrait camera content (0.75) -> sides cropped
        mapper.update(1080, 2400, 0.75f)
        val out = FloatArray(2)
        mapper.imageToScreen(0.5f, 0.5f, out)
        assertEquals(0.5f, out[0], 1e-4f)
        assertEquals(0.5f, out[1], 1e-4f)
        mapper.imageToScreen(0.0f, 0.5f, out)
        assertEquals(-0.3333f, out[0], 1e-3f)
        mapper.imageToScreen(0.5f, 0.0f, out)
        assertEquals(0.0f, out[1], 1e-4f)
    }

    @Test
    fun quaternionFromRotationMatrix_roundTrips() {
        val axes = arrayOf(
            Vec3(1f, 0f, 0f), Vec3(0f, 1f, 0f), Vec3(0f, 0f, 1f),
            Vec3(0.577f, 0.577f, 0.577f), Vec3(-0.6f, 0.8f, 0f)
        )
        for (rawAxis in axes) {
            val axis = rawAxis.normalized()
            for (deg in floatArrayOf(15f, 60f, 120f, 179f)) {
                val q = Quat.fromAxisAngle(axis.x, axis.y, axis.z, Math.toRadians(deg.toDouble()).toFloat())
                val m = FloatArray(9)
                q.toMatrix3(m)
                val back = Quat.fromRotationMatrix(m)
                assertTrue("angle mismatch for $axis $deg", q.angleTo(back) < 1e-3f)
            }
        }
    }

    @Test
    fun quaternionRotate_matchesMatrixRotation() {
        val q = Quat.fromAxisAngle(0f, 1f, 0f, (Math.PI / 2).toFloat())
        val v = q.rotate(Vec3(1f, 0f, 0f))
        // +90 deg about +Y maps +X onto -Z
        assertEquals(0f, v.x, 1e-5f)
        assertEquals(0f, v.y, 1e-5f)
        assertEquals(-1f, v.z, 1e-5f)
    }

    @Test
    fun quaternionSlerp_hitsEndpointsAndMidpoint() {
        val a = Quat.identity()
        val b = Quat.fromAxisAngle(0f, 0f, 1f, (Math.PI / 2).toFloat())
        val out = Quat.identity()
        Quat.slerp(a, b, 0f, out)
        assertTrue(a.angleTo(out) < 1e-4f)
        Quat.slerp(a, b, 1f, out)
        assertTrue(b.angleTo(out) < 1e-4f)
        Quat.slerp(a, b, 0.5f, out)
        val expected = Quat.fromAxisAngle(0f, 0f, 1f, (Math.PI / 4).toFloat())
        assertTrue("slerp midpoint should be 45 deg", expected.angleTo(out) < 1e-3f)
        // in-place aliasing must be safe
        val alias = a.copy()
        Quat.slerp(alias, b, 0.5f, alias)
        assertTrue(expected.angleTo(alias) < 1e-3f)
    }

    @Test
    fun quaternionIntegration_matchesExponentialMap() {
        val q = Quat.identity()
        val w = Vec3(0f, 0f, 2f) // 2 rad/s about Z
        val dt = 1f / 60f
        val steps = 60
        repeat(steps) {
            val qx = q.x; val qy = q.y; val qz = q.z; val qw = q.w
            val dx = w.x * qw + w.y * qz - w.z * qy
            val dy = w.y * qw + w.z * qx - w.x * qz
            val dz = w.z * qw + w.x * qy - w.y * qx
            val dw = -(w.x * qx + w.y * qy + w.z * qz)
            q.x = qx + 0.5f * dt * dx
            q.y = qy + 0.5f * dt * dy
            q.z = qz + 0.5f * dt * dz
            q.w = qw + 0.5f * dt * dw
            q.normalize()
        }
        val expected = Quat.fromAxisAngle(0f, 0f, 1f, 2f)
        assertTrue("60 steps at 2 rad/s should be ~2 rad (got ${expected.angleTo(q)})", expected.angleTo(q) < 0.02f)
        assertTrue(abs(q.w - expected.w) < 0.02f)
    }
}
