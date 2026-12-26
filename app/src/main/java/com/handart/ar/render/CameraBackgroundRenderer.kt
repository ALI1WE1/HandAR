package com.handart.ar.render

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.util.Log
import android.view.Surface
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.core.content.ContextCompat
import kotlin.math.abs

/**
 * Renders the live camera stream as a full-screen background inside the GL scene.
 *
 * CameraX writes preview frames into a [SurfaceTexture] backed by an external OES texture.
 * We draw that texture with a center-crop ("cover") transform so the preview always fills
 * the viewport without distortion. Because the camera is part of the GL scene, the 3D
 * objects and the bloom pass composite correctly on top of it, and normal Android views
 * (the glass HUD) can simply sit above the GLSurfaceView.
 */
class CameraBackgroundRenderer(private val context: Context) {

    /** Invoked (from a binder thread) whenever a new camera frame is available. */
    var onFrameAvailable: (() -> Unit)? = null

    /**
     * Aspect ratio (width / height) of the *upright* camera content.
     * A portrait-locked phone using the back camera receives landscape buffers rotated by 90°,
     * so the upright aspect is height / width of the buffer resolution.
     */
    @Volatile
    var contentAspect: Float = 0.75f
        private set

    private var bufferWidth = 0
    private var bufferHeight = 0

    private var program = 0
    private var textureId = 0
    private var vao = 0
    private var vbo = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    private var pendingRequest: SurfaceRequest? = null

    /** Surfaces handed to CameraX from a previous GL context, released once it is safe. */
    private val retired = ArrayList<Pair<Surface, SurfaceTexture>>()
    private var uTexMatrixLoc = -1
    private var uScaleLoc = -1
    private var uTextureLoc = -1
    private val texMatrix = FloatArray(16)

    @Volatile
    private var hasFrame = false

    @Volatile
    var frameCount: Long = 0L
        private set

    /** Exposed to CameraX; fulfils the request once the GL context (and texture) exists. */
    val surfaceProvider: Preview.SurfaceProvider = Preview.SurfaceProvider { request ->
        provideSurface(request)
    }

    /**
     * Called from [ArRenderer.onSurfaceCreated]. A fresh GL context means any previous
     * SurfaceTexture is unusable, so new ones are created here. Surfaces from the previous
     * context are released only now, when the camera can no longer be writing into them.
     */
    fun createOnGlThread() {
        for ((oldSurface, oldTexture) in retired) {
            try {
                oldTexture.setOnFrameAvailableListener(null)
                oldTexture.release()
            } catch (_: Throwable) {
            }
            try {
                oldSurface.release()
            } catch (_: Throwable) {
            }
        }
        retired.clear()

        program = GlUtil.link(VERTEX_SHADER, FRAGMENT_SHADER)
        uTexMatrixLoc = GLES30.glGetUniformLocation(program, "uTexMatrix")
        uScaleLoc = GLES30.glGetUniformLocation(program, "uScale")
        uTextureLoc = GLES30.glGetUniformLocation(program, "uTexture")

        val textures = IntArray(1)
        GLES30.glGenTextures(1, textures, 0)
        textureId = textures[0]
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

        val st = SurfaceTexture(textureId)
        st.setOnFrameAvailableListener {
            hasFrame = true
            frameCount++
            onFrameAvailable?.invoke()
        }
        surfaceTexture = st
        hasFrame = false

        // Full-screen quad: x, y, u, v
        val quad = floatArrayOf(
            -1f, -1f, 0f, 0f,
            1f, -1f, 1f, 0f,
            -1f, 1f, 0f, 1f,
            1f, 1f, 1f, 1f
        )
        val vaoIds = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoIds, 0)
        vao = vaoIds[0]
        val vboIds = IntArray(1)
        GLES30.glGenBuffers(1, vboIds, 0)
        vbo = vboIds[0]
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            quad.size * 4,
            GlUtil.floatBuffer(quad),
            GLES30.GL_STATIC_DRAW
        )
        val stride = 4 * 4
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, stride, 2 * 4)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

        // Fulfil a request that arrived while the GL surface was not ready yet.
        val pending = pendingRequest
        pendingRequest = null
        if (pending != null) provideSurface(pending)
    }

    /**
     * Must be called when the GLSurfaceView is paused (its EGL context is about to be
     * destroyed). The live SurfaceTexture is retired so the next CameraX request waits
     * for the new GL context instead of being fulfilled with a dead texture.
     */
    fun onGlPaused() {
        val s = surface
        val st = surfaceTexture
        if (s != null && st != null) retired.add(s to st)
        surface = null
        surfaceTexture = null
        pendingRequest = null
        hasFrame = false
    }

    /** Releases everything; call from Activity.onDestroy after the camera has stopped. */
    fun release() {
        for ((oldSurface, oldTexture) in retired) {
            try { oldTexture.release() } catch (_: Throwable) { }
            try { oldSurface.release() } catch (_: Throwable) { }
        }
        retired.clear()
        try { surfaceTexture?.setOnFrameAvailableListener(null) } catch (_: Throwable) { }
        try { surfaceTexture?.release() } catch (_: Throwable) { }
        try { surface?.release() } catch (_: Throwable) { }
        surfaceTexture = null
        surface = null
        hasFrame = false
    }

    private fun provideSurface(request: SurfaceRequest) {
        val st = surfaceTexture
        if (st == null) {
            // GL context not ready yet: remember the request and fulfil it in createOnGlThread().
            pendingRequest = request
            return
        }
        try {
            val resolution = request.resolution
            bufferWidth = resolution.width
            bufferHeight = resolution.height
            // Initial guess for a portrait-locked back camera (landscape buffer, rotated by 90°).
            // draw() refines this from the actual SurfaceTexture transform matrix.
            contentAspect = resolution.height.toFloat() / resolution.width.toFloat()
            st.setDefaultBufferSize(resolution.width, resolution.height)
            val s = surface ?: Surface(st).also { surface = it }
            request.provideSurface(s, ContextCompat.getMainExecutor(context)) { _ -> }
        } catch (t: Throwable) {
            Log.w(TAG, "provideSurface failed: ${t.message}")
        }
    }

    /** Draws the camera frame (or a dark placeholder before the first frame) and clears depth. */
    fun draw(viewWidth: Int, viewHeight: Int) {
        GLES30.glViewport(0, 0, viewWidth, viewHeight)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glDepthMask(true)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glClearColor(0.015f, 0.02f, 0.035f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val st = surfaceTexture
        if (st == null || program == 0 || !hasFrame) return

        try {
            st.updateTexImage()
            st.getTransformMatrix(texMatrix)
        } catch (t: Throwable) {
            Log.w(TAG, "updateTexImage failed: ${t.message}")
            return
        }

        // Detect whether the camera transform rotates the buffer by 90/270 degrees and derive
        // the upright content aspect from it. This keeps the preview, the fingertip cursor and
        // the 3D mapping consistent on every device without hard-coding the sensor orientation.
        if (bufferWidth > 0 && bufferHeight > 0) {
            val rotated = abs(texMatrix[0]) < 0.5f && abs(texMatrix[1]) > 0.5f
            val aspect = if (rotated) {
                bufferHeight.toFloat() / bufferWidth.toFloat()
            } else {
                bufferWidth.toFloat() / bufferHeight.toFloat()
            }
            if (abs(aspect - contentAspect) > 0.002f) contentAspect = aspect
        }

        val screenAspect = viewWidth.toFloat() / viewHeight.toFloat()
        var scaleX = 1f
        var scaleY = 1f
        if (screenAspect < contentAspect) {
            scaleX = contentAspect / screenAspect
        } else {
            scaleY = screenAspect / contentAspect
        }

        GLES30.glUseProgram(program)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES30.glUniform1i(uTextureLoc, 0)
        GLES30.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
        GLES30.glUniform2f(uScaleLoc, scaleX, scaleY)
        GLES30.glBindVertexArray(vao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
        GLES30.glUseProgram(0)
    }

    companion object {
        private const val TAG = "CameraBackground"

        private const val VERTEX_SHADER = """#version 300 es
uniform mat4 uTexMatrix;
uniform vec2 uScale;
layout(location = 0) in vec2 aPosition;
layout(location = 1) in vec2 aTexCoord;
out vec2 vTex;
void main() {
    gl_Position = vec4(aPosition * uScale, 0.0, 1.0);
    vTex = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
uniform samplerExternalOES uTexture;
in vec2 vTex;
out vec4 fragColor;
void main() {
    vec3 c = texture(uTexture, vTex).rgb;
    fragColor = vec4(c, 1.0);
}
"""
    }
}
