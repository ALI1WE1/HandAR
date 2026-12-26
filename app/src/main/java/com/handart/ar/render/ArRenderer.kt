package com.handart.ar.render

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.util.Log
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotYetAvailableException
import com.handart.ar.core.AppConfig
import com.handart.ar.core.HandScreenMapper
import com.handart.ar.core.Vec3
import com.handart.ar.core.WorldCamera
import com.handart.ar.scene.SceneController
import com.handart.ar.tracking.HandTrackingEngine
import com.handart.ar.ui.HudSnapshot
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max

/**
 * GL thread entry point. Each frame it:
 *   1. advances the ARCore session and installs the camera pose into [WorldCamera],
 *   2. feeds ARCore's CPU camera image to the hand tracker (throttled, off-thread),
 *   3. steps the simulation (gestures + physics) in world space,
 *   4. draws the ARCore camera background, detected planes, cubes and the bloom pass,
 *   5. publishes a HUD snapshot at ~30 Hz.
 *
 * An adaptive controller disables bloom and lowers the hand-tracking rate when the
 * device cannot hold a smooth frame rate.
 */
class ArRenderer(
    private val camera: WorldCamera,
    private val scene: SceneController,
    private val background: CameraBackgroundRenderer,
    private val planeRenderer: PlaneRenderer,
    private val sessionProvider: () -> Session?,
    private val onHud: (HudSnapshot) -> Unit
) : GLSurfaceView.Renderer {

    @Volatile
    var engine: HandTrackingEngine? = null

    /** Current display rotation (Surface.ROTATION_*), set by the activity before resume. */
    @Volatile
    var displayRotation: Int = 0

    /** Invoked on the GL thread when AR tracking or the number of detected planes changes. */
    var onArStatus: ((tracking: Boolean, planeCount: Int) -> Unit)? = null

    val isLowPower: Boolean get() = lowPower

    private val cubeMesh = CubeMesh()
    private val cubeRenderer = CubeRenderer(cubeMesh)
    private val glowRenderer = GlowRenderer()

    private var viewW = 1
    private var viewH = 1

    private var lastFrameNs = 0L
    private var fpsAccumTime = 0f
    private var fpsAccumFrames = 0
    private var fps = 0
    private var hudAccum = 0f

    private var lowPower = false
    private var slowWindows = 0
    private var fastWindows = 0

    private var glReady = false
    private var boundSession: Session? = null
    private var geometryDirty = true
    private var handMappingDirty = true

    private var lastStatusTracking = true
    private var lastStatusPlanes = -1

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        glReady = false
        boundSession = null
        geometryDirty = true
        handMappingDirty = true
        try {
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            GLES30.glDepthFunc(GLES30.GL_LEQUAL)
            GLES30.glEnable(GLES30.GL_CULL_FACE)
            GLES30.glCullFace(GLES30.GL_BACK)
            GLES30.glFrontFace(GLES30.GL_CCW)
            GLES30.glDisable(GLES30.GL_BLEND)

            background.createOnGlThread()
            planeRenderer.create()
            cubeMesh.build()
            cubeRenderer.create()
            glowRenderer.create()
            glReady = true
        } catch (t: Throwable) {
            Log.e(TAG, "GL init failed", t)
        }
        lastFrameNs = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewW = max(1, width)
        viewH = max(1, height)
        camera.setViewport(viewW, viewH)
        geometryDirty = true
        handMappingDirty = true
        glowRenderer.resize(viewW, viewH)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (!glReady) return

        val nowNs = System.nanoTime()
        var dt = if (lastFrameNs == 0L) 0.016f else (nowNs - lastFrameNs) / 1_000_000_000f
        lastFrameNs = nowNs
        dt = dt.coerceIn(0.001f, 0.05f)

        // ---- FPS measurement + adaptive quality
        fpsAccumTime += dt
        fpsAccumFrames++
        if (fpsAccumTime >= 0.5f) {
            fps = (fpsAccumFrames / fpsAccumTime).toInt()
            fpsAccumTime = 0f
            fpsAccumFrames = 0
            adaptPerformance(fps)
        }

        val session = sessionProvider()
        if (session == null) {
            background.clear(viewW, viewH)
            return
        }
        if (boundSession !== session) {
            session.setCameraTextureName(background.textureId)
            boundSession = session
            geometryDirty = true
        }
        if (geometryDirty) {
            session.setDisplayGeometry(displayRotation, viewW, viewH)
            geometryDirty = false
        }

        val frame: Frame = try {
            session.update()
        } catch (t: Throwable) {
            Log.w(TAG, "session.update failed: ${t.message}")
            background.clear(viewW, viewH)
            return
        }

        if (frame.hasDisplayGeometryChanged() || handMappingDirty) {
            background.updateUv(frame)
            // Only clear the flag once the tracker actually received the new mapping; the
            // engine may still be loading its model during the first frames.
            if (updateHandMapping(frame)) handMappingDirty = false
        }

        // ---- 1. camera pose -> world camera
        val arCamera = frame.camera
        arCamera.getViewMatrix(camera.view, 0)
        arCamera.getProjectionMatrix(camera.projection, 0, AppConfig.AR_NEAR, AppConfig.AR_FAR)
        camera.refresh()
        camera.tracking = arCamera.trackingState == TrackingState.TRACKING

        // ---- 2. hand tracking from ARCore's CPU image
        submitCameraImage(frame)

        // ---- 3. simulate in world space (hit testing uses this frame's planes)
        scene.hitTest = { u, v -> hitTest(frame, u, v) }
        scene.update(dt, engine?.latestFrame)
        scene.hitTest = null

        val planes = session.getAllTrackables(Plane::class.java)
        reportStatus(camera.tracking, planes)

        // ---- 4. camera background (also clears colour + depth)
        background.draw(viewW, viewH)

        // ---- 5. detected planes (faint surfaces)
        planeRenderer.draw(camera.viewProjection, planes)

        // ---- 6. cubes
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glFrontFace(GLES30.GL_CCW)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        cubeRenderer.setCamera(camera.view, camera.projection)
        for (i in scene.cubes.indices) cubeRenderer.drawCube(scene.cubes[i], scene.timeSec)

        // ---- 7. bloom for selected / spawning / grabbed cubes
        if (glowRenderer.enabled && glowRenderer.supported) {
            glowRenderer.begin()
            for (i in scene.cubes.indices) {
                val c = scene.cubes[i]
                val strength = c.selectedAmount * 0.85f + c.flash * 0.9f
                if (strength > 0.02f) cubeRenderer.drawGlow(c, scene.timeSec, strength)
            }
            glowRenderer.endAndComposite(viewW, viewH, 0.9f)
        }

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, viewW, viewH)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)

        // ---- 8. HUD (~30 Hz)
        hudAccum += dt
        if (hudAccum >= 0.033f) {
            hudAccum = 0f
            scene.refreshHud(fps)
            onHud(scene.hud)
        }
    }

    /**
     * Derives the landmark->screen mapping for the current display geometry from ARCore:
     * the affine IMAGE_NORMALIZED -> VIEW_NORMALIZED (three probe points) and the clockwise
     * rotation MediaPipe must apply to the raw camera buffer to make it upright.
     */
    private fun updateHandMapping(frame: Frame): Boolean {
        val eng = engine ?: return false
        val probes = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f)
        val out = FloatArray(6)
        try {
            frame.transformCoordinates2d(
                Coordinates2d.IMAGE_NORMALIZED, probes,
                Coordinates2d.VIEW_NORMALIZED, out
            )
        } catch (t: Throwable) {
            Log.w(TAG, "hand mapping failed: ${t.message}")
            return false
        }
        val affine = HandScreenMapper.affineFromPoints(out[0], out[1], out[2], out[3], out[4], out[5])
        // Where does the raw top-left corner land in the view? That tells us the rotation.
        val rotation = when {
            out[0] < 0.5f && out[1] < 0.5f -> 0
            out[0] > 0.5f && out[1] < 0.5f -> 90
            out[0] > 0.5f && out[1] > 0.5f -> 180
            else -> 270
        }
        eng.setScreenMapping(affine, rotation)
        return true
    }

    private fun submitCameraImage(frame: Frame) {
        val eng = engine ?: return
        if (!eng.isReady) return
        try {
            val image = frame.acquireCameraImage()
            eng.submit(image)
        } catch (e: NotYetAvailableException) {
            // No new CPU image this frame; the tracker simply keeps its previous result.
        } catch (t: Throwable) {
            Log.w(TAG, "acquireCameraImage failed: ${t.message}")
        }
    }

    /** ARCore hit test at a normalized screen point; only real, tracked planes count. */
    private fun hitTest(frame: Frame, u: Float, v: Float): SceneController.HitInfo? {
        val hits = try {
            frame.hitTest(u * viewW, v * viewH)
        } catch (t: Throwable) {
            return null
        }
        for (hit in hits) {
            val trackable = hit.trackable
            if (trackable !is Plane) continue
            if (trackable.trackingState != TrackingState.TRACKING) continue
            val pose = hit.hitPose
            if (!trackable.isPoseInPolygon(pose)) continue
            val y = pose.yAxis
            return SceneController.HitInfo(
                Vec3(pose.tx(), pose.ty(), pose.tz()),
                Vec3(y[0], y[1], y[2])
            )
        }
        return null
    }

    private fun reportStatus(tracking: Boolean, planes: Collection<Plane>) {
        var count = 0
        for (p in planes) {
            if (p.trackingState == TrackingState.TRACKING && p.subsumedBy == null) count++
        }
        if (tracking == lastStatusTracking && count == lastStatusPlanes) return
        lastStatusTracking = tracking
        lastStatusPlanes = count
        onArStatus?.invoke(tracking, count)
    }

    private fun adaptPerformance(fpsNow: Int) {
        if (fpsNow <= 0) return
        if (fpsNow < 26) {
            slowWindows++
            fastWindows = 0
        } else if (fpsNow > 42) {
            fastWindows++
            slowWindows = 0
        } else {
            slowWindows = 0
            fastWindows = 0
        }

        if (!lowPower && slowWindows >= 3) {
            lowPower = true
            glowRenderer.enabled = false
            engine?.minIntervalMs = 1000L / AppConfig.ANALYSIS_FPS_LOW_POWER
            Log.i(TAG, "Low-power mode ON (fps=$fpsNow)")
        } else if (lowPower && fastWindows >= 8) {
            lowPower = false
            glowRenderer.enabled = true
            engine?.minIntervalMs = 1000L / AppConfig.ANALYSIS_FPS_NORMAL
            Log.i(TAG, "Low-power mode OFF (fps=$fpsNow)")
        }
    }

    companion object {
        private const val TAG = "ArRenderer"
    }
}
