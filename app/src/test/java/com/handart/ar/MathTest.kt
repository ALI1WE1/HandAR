package com.handart.ar

import com.handart.ar.core.AppConfig
import com.handart.ar.core.HandScreenMapper
import com.handart.ar.core.Quat
import com.handart.ar.core.Vec3
import com.handart.ar.core.WorldCamera
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MathTest {

    @Test
    fun screenRayRoundTrip_matchesProjection() {
        val camera = WorldCamera()
        camera.setDefault(1080f / 2400f, AppConfig.FOV_Y_DEG)
        val world = Vec3()
        val screen = FloatArray(3)
        for (su in floatArrayOf(0.2f, 0.5f, 0.83f)) {
            for (sv in floatArrayOf(0.15f, 0.5f, 0.9f)) {
                camera.rayPoint(su, sv, 1.3f, world)
                assertEquals(-1.3f, world.z, 1e-4f)
                assertTrue(camera.project(world, screen))
                assertEquals(su, screen[0], 1e-4f)
                assertEquals(sv, screen[1], 1e-4f)
                assertEquals(1.3f, screen[2], 1e-4f)
            }
        }
    }

    @Test
    fun normalizedRadius_isHalfOfProjectedExtent() {
        val camera = WorldCamera()
        camera.setDefault(1080f / 2400f, AppConfig.FOV_Y_DEG)
        val depth = 1.15f
        val half = 0.12f
        val r = camera.normalizedRadius(half, depth)
        val out = FloatArray(3)
        camera.project(Vec3(0f, half, -depth), out)
        assertEquals(0.5f - r, out[1], 1e-4f)
    }

    @Test
    fun cameraPose_unprojectsThroughTheTrackedPose() {
        val camera = WorldCamera()
        camera.setDefault(1080f / 2400f, AppConfig.FOV_Y_DEG)
        // camera at (0.4, 1.2, 0.8), yawed 35 degrees and pitched down 10 degrees
        val q = Quat.fromAxisAngle(0f, 1f, 0f, Math.toRadians(35.0).toFloat()) *
            Quat.fromAxisAngle(1f, 0f, 0f, Math.toRadians(-10.0).toFloat())
        val r = FloatArray(16)
        WorldCamera.identity(r)
        q.toMatrix(r, 0)
        val px = 0.4f
        val py = 1.2f
        val pz = 0.8f
        val v = FloatArray(16)
        // view rotation = R^T, translation = -R^T * pos
        v[0] = r[0]; v[1] = r[4]; v[2] = r[8]
        v[4] = r[1]; v[5] = r[5]; v[6] = r[9]
        v[8] = r[2]; v[9] = r[6]; v[10] = r[10]
        v[15] = 1f
        v[12] = -(v[0] * px + v[4] * py + v[8] * pz)
        v[13] = -(v[1] * px + v[5] * py + v[9] * pz)
        v[14] = -(v[2] * px + v[6] * py + v[10] * pz)
        System.arraycopy(v, 0, camera.view, 0, 16)
        camera.refresh()

        assertEquals(px, camera.position.x, 1e-4f)
        assertEquals(py, camera.position.y, 1e-4f)
        assertEquals(pz, camera.position.z, 1e-4f)
        val fwd = q.rotate(Vec3(0f, 0f, -1f))
        assertEquals(fwd.x, camera.forward.x, 1e-4f)
        assertEquals(fwd.y, camera.forward.y, 1e-4f)
        assertEquals(fwd.z, camera.forward.z, 1e-4f)

        val out = FloatArray(3)
        val p = Vec3()
        for (su in floatArrayOf(0.3f, 0.5f, 0.72f)) {
            for (sv in floatArrayOf(0.25f, 0.5f, 0.8f)) {
                camera.rayPoint(su, sv, 2.0f, p)
                assertTrue(camera.project(p, out))
                assertEquals(su, out[0], 1e-4f)
                assertEquals(sv, out[1], 1e-4f)
                assertEquals(2.0f, out[2], 1e-3f)
            }
        }
    }

    @Test
    fun rayPlaneHit_intersectsCameraFacingPlane() {
        val camera = WorldCamera()
        camera.setDefault(0.45f, AppConfig.FOV_Y_DEG)
        val planePoint = Vec3(0f, 0f, -1.5f)
        val normal = Vec3(0f, 0f, 1f)
        val hit = Vec3()
        assertTrue(camera.rayPlaneHit(0.25f, 0.75f, planePoint, normal, hit))
        assertEquals(-1.5f, hit.z, 1e-4f)
        val out = FloatArray(3)
        assertTrue(camera.project(hit, out))
        assertEquals(0.25f, out[0], 1e-4f)
        assertEquals(0.75f, out[1], 1e-4f)
        assertTrue("a plane behind the camera is not hit", !camera.rayPlaneHit(0.5f, 0.5f, Vec3(0f, 0f, 1f), normal, hit))
        assertTrue("a plane parallel to the ray is not hit", !camera.rayPlaneHit(0.5f, 0.5f, planePoint, Vec3(0f, 1f, 0f), hit))
    }

    @Test
    fun handScreenMapper_undoesRotationAndAppliesAffine() {
        val identity = HandScreenMapper.affineFromPoints(0f, 0f, 1f, 0f, 0f, 1f)
        val out = FloatArray(2)
        // no rotation: upright == raw
        HandScreenMapper.map(0.2f, 0.3f, 0, identity, out)
        assertEquals(0.2f, out[0], 1e-5f)
        assertEquals(0.3f, out[1], 1e-5f)
        // 90 deg clockwise: raw top-left becomes the upright top-right
        HandScreenMapper.map(0.2f, 0.3f, 90, identity, out)
        assertEquals(0.3f, out[0], 1e-5f)
        assertEquals(0.8f, out[1], 1e-5f)
        HandScreenMapper.map(0.2f, 0.3f, 180, identity, out)
        assertEquals(0.8f, out[0], 1e-5f)
        assertEquals(0.7f, out[1], 1e-5f)
        HandScreenMapper.map(0.2f, 0.3f, 270, identity, out)
        assertEquals(0.7f, out[0], 1e-5f)
        assertEquals(0.2f, out[1], 1e-5f)

        // affine: scale + offset (as ARCore's center-crop produces)
        val affine = HandScreenMapper.affineFromPoints(0.1f, 0.2f, 1.1f, 0.2f, 0.1f, 1.2f)
        HandScreenMapper.map(0.5f, 0.5f, 0, affine, out)
        assertEquals(0.6f, out[0], 1e-5f)
        assertEquals(0.7f, out[1], 1e-5f)

        // upright aspect swaps for 90 / 270
        assertEquals(0.75f, HandScreenMapper.uprightAspect(640, 480, 90), 1e-5f)
        assertEquals(0.75f, HandScreenMapper.uprightAspect(640, 480, 270), 1e-5f)
        assertEquals(640f / 480f, HandScreenMapper.uprightAspect(640, 480, 0), 1e-5f)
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
