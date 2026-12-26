package com.handart.ar.render

import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.util.Log
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame

/**
 * Draws ARCore's camera image as a full-screen background inside the GL scene.
 *
 * ARCore writes the camera stream into the external OES texture registered with
 * `Session.setCameraTextureName()` (done by the renderer). Every time the display geometry
 * changes, the texture coordinates are obtained from
 * `Frame.transformCoordinates2d(OPENGL_NDC -> TEXTURE_NORMALIZED)`. That single transform
 * carries display rotation and aspect-ratio cropping, so the background, the fingertip
 * cursor (mapped from the same ARCore transform) and the 3D projection all agree.
 */
class CameraBackgroundRenderer {

    /** OES texture id, created on the GL thread; register it with the ARCore session. */
    var textureId = 0
        private set

    private var program = 0
    private var vao = 0
    private var vbo = 0
    private var uTextureLoc = -1

    // Interleaved x, y, u, v for a full-screen triangle strip.
    private val quad = FloatArray(16)
    private val ndc = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val uv = FloatArray(8)
    private var hasUv = false

    /** Must be called from [ArRenderer.onSurfaceCreated]. Returns the new texture id. */
    fun createOnGlThread(): Int {
        program = GlUtil.link(VERTEX_SHADER, FRAGMENT_SHADER)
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

        quad[0] = -1f; quad[1] = -1f
        quad[4] = 1f; quad[5] = -1f
        quad[8] = -1f; quad[9] = 1f
        quad[12] = 1f; quad[13] = 1f

        val vaoIds = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoIds, 0)
        vao = vaoIds[0]
        val vboIds = IntArray(1)
        GLES30.glGenBuffers(1, vboIds, 0)
        vbo = vboIds[0]
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.size * 4, GlUtil.floatBuffer(quad), GLES30.GL_DYNAMIC_DRAW)
        val stride = 4 * 4
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, stride, 2 * 4)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

        hasUv = false
        return textureId
    }

    /** Recomputes and uploads the texture coordinates for the current display geometry. */
    fun updateUv(frame: Frame) {
        if (program == 0) return
        try {
            frame.transformCoordinates2d(
                Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
                ndc,
                Coordinates2d.TEXTURE_NORMALIZED,
                uv
            )
            for (i in 0 until 4) {
                quad[i * 4 + 2] = uv[i * 2]
                quad[i * 4 + 3] = uv[i * 2 + 1]
            }
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
            GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, quad.size * 4, GlUtil.floatBuffer(quad))
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
            hasUv = true
        } catch (t: Throwable) {
            Log.w(TAG, "updateUv failed: ${t.message}")
        }
    }

    /** Clears colour and depth to the dark placeholder (used before the first camera frame). */
    fun clear(viewWidth: Int, viewHeight: Int) {
        GLES30.glViewport(0, 0, viewWidth, viewHeight)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glDepthMask(true)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glClearColor(0.015f, 0.02f, 0.035f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
    }

    /** Draws the camera frame (or a dark placeholder before the first frame) and clears depth. */
    fun draw(viewWidth: Int, viewHeight: Int) {
        clear(viewWidth, viewHeight)
        if (program == 0 || !hasUv) return

        GLES30.glUseProgram(program)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES30.glUniform1i(uTextureLoc, 0)
        GLES30.glBindVertexArray(vao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
        GLES30.glUseProgram(0)
    }

    companion object {
        private const val TAG = "CameraBackground"

        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPosition;
layout(location = 1) in vec2 aTexCoord;
out vec2 vTex;
void main() {
    gl_Position = vec4(aPosition, 0.0, 1.0);
    vTex = aTexCoord;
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
