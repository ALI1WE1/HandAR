package com.handart.ar.render

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.util.Log
import com.handart.ar.core.AppConfig
import com.handart.ar.core.ViewMapper
import com.handart.ar.scene.SceneController
import com.handart.ar.tracking.HandTrackingEngine
import com.handart.ar.ui.HudSnapshot
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max

/**
 * GL thread entry point. Each frame it:
 *   1. steps the simulation (gestures + physics) with the latest tracking result,
 *   2. draws the camera background,
 *   3. draws contact shadows, cubes and the bloom pass,
 *   4. publishes a HUD snapshot at ~30 Hz.
 *
 * An adaptive controller disables bloom and lowers the hand-tracking rate when the
 * device cannot hold a smooth frame rate.
 */
class ArRenderer(
    private val mapper: ViewMapper,
    private val scene: SceneController,
    private val background: CameraBackgroundRenderer,
    private val onHud: (HudSnapshot) -> Unit
) : GLSurfaceView.Renderer {

    @Volatile
    var engine: HandTrackingEngine? = null

    val isLowPower: Boolean get() = lowPower

    private val cubeMesh = CubeMesh()
    private val cubeRenderer = CubeRenderer(cubeMesh)
    private val shadowRenderer = ShadowRenderer()
    private val glowRenderer = GlowRenderer()

    private var viewW = 1
    private var viewH = 1
    private var lastProjectionAspect = -1f

    private var lastFrameNs = 0L
    private var fpsAccumTime = 0f
    private var fpsAccumFrames = 0
    private var fps = 0
    private var hudAccum = 0f

    private var lowPower = false
    private var slowWindows = 0
    private var fastWindows = 0

    private var glReady = false

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        glReady = false
        try {
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            GLES30.glDepthFunc(GLES30.GL_LEQUAL)
            GLES30.glEnable(GLES30.GL_CULL_FACE)
            GLES30.glCullFace(GLES30.GL_BACK)
            GLES30.glFrontFace(GLES30.GL_CCW)
            GLES30.glDisable(GLES30.GL_BLEND)

            background.createOnGlThread()
            cubeMesh.build()
            cubeRenderer.create()
            shadowRenderer.create()
            glowRenderer.create()
            glReady = true
        } catch (t: Throwable) {
            Log.e(TAG, "GL init failed", t)
        }
        lastFrameNs = 0L
        lastProjectionAspect = -1f
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewW = max(1, width)
        viewH = max(1, height)
        mapper.update(viewW, viewH, background.contentAspect)
        cubeRenderer.setProjection(mapper.screenAspect, mapper.fovYDeg)
        lastProjectionAspect = mapper.screenAspect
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

        // keep the mapping in sync with the camera aspect (known once the camera is bound)
        mapper.update(viewW, viewH, background.contentAspect)
        if (mapper.screenAspect != lastProjectionAspect) {
            cubeRenderer.setProjection(mapper.screenAspect, mapper.fovYDeg)
            lastProjectionAspect = mapper.screenAspect
        }

        // ---- 1. simulate
        scene.update(dt, engine?.latestFrame)

        // ---- 2. camera background (also clears colour + depth)
        background.draw(viewW, viewH)

        // ---- 3. soft contact shadows
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDepthMask(true)
        shadowRenderer.begin(cubeRenderer.projection)
        for (i in scene.cubes.indices) shadowRenderer.draw(scene.cubes[i])
        shadowRenderer.end()

        // ---- 4. cubes
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glFrontFace(GLES30.GL_CCW)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        for (i in scene.cubes.indices) cubeRenderer.drawCube(scene.cubes[i], scene.timeSec)

        // ---- 5. bloom for selected / spawning / grabbed cubes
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

        // ---- 6. HUD (~30 Hz)
        hudAccum += dt
        if (hudAccum >= 0.033f) {
            hudAccum = 0f
            scene.refreshHud(fps)
            onHud(scene.hud)
        }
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
