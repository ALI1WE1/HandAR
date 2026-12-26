package com.handart.ar.render

import android.opengl.GLES30
import com.google.ar.core.Plane
import com.google.ar.core.TrackingState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Draws the planes ARCore has detected as a faint translucent surface with a soft border.
 *
 * Seeing the detected floor / table / wall is what makes placement predictable: the cube
 * lands exactly on the highlighted surface under the fingertip. Planes are drawn with
 * blending on and depth writes off, after the camera background and before the cubes.
 */
class PlaneRenderer {

    private var program = 0
    private var vao = 0
    private var vbo = 0
    private var uMvp = -1
    private var uColor = -1

    private var vertices = FloatArray(64 * 3)
    private var buffer: FloatBuffer? = null
    private val pose = FloatArray(16)
    private val mvp = FloatArray(16)

    fun create() {
        program = GlUtil.link(VERTEX_SHADER, FRAGMENT_SHADER)
        uMvp = GLES30.glGetUniformLocation(program, "uMvp")
        uColor = GLES30.glGetUniformLocation(program, "uColor")

        val vaoIds = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoIds, 0)
        vao = vaoIds[0]
        val vboIds = IntArray(1)
        GLES30.glGenBuffers(1, vboIds, 0)
        vbo = vboIds[0]
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 3 * 4, 0)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    /** [viewProjection] is the camera's combined matrix; [planes] comes from the session. */
    fun draw(viewProjection: FloatArray, planes: Collection<Plane>) {
        if (program == 0) return

        GLES30.glUseProgram(program)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glUniformMatrix4fv(uMvp, 1, false, viewProjection, 0)

        for (plane in planes) {
            if (plane.trackingState != TrackingState.TRACKING) continue
            if (plane.subsumedBy != null) continue
            val poly = plane.polygon ?: continue
            val count = poly.remaining() / 2
            if (count < 3) continue

            if (vertices.size < count * 3) vertices = FloatArray(count * 3)
            val center = plane.centerPose
            center.toMatrix(pose, 0)
            var o = 0
            val base = poly.position()
            for (i in 0 until count) {
                val x = poly.get(base + i * 2)
                val z = poly.get(base + i * 2 + 1)
                vertices[o++] = pose[0] * x + pose[8] * z + pose[12]
                vertices[o++] = pose[1] * x + pose[9] * z + pose[13]
                vertices[o++] = pose[2] * x + pose[10] * z + pose[14]
            }

            val fb = ensureBuffer(count * 3)
            fb.clear()
            fb.put(vertices, 0, count * 3)
            fb.position(0)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, count * 3 * 4, fb, GLES30.GL_DYNAMIC_DRAW)

            val fillAlpha = if (plane.type == Plane.Type.VERTICAL) 0.05f else 0.08f
            GLES30.glUniform4f(uColor, 0.50f, 0.86f, 1.0f, fillAlpha)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_FAN, 0, count)

            GLES30.glUniform4f(uColor, 0.62f, 0.92f, 1.0f, 0.42f)
            GLES30.glLineWidth(2f)
            GLES30.glDrawArrays(GLES30.GL_LINE_LOOP, 0, count)
        }

        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glUseProgram(0)
    }

    private fun ensureBuffer(floats: Int): FloatBuffer {
        var b = buffer
        if (b == null || b.capacity() < floats) {
            b = ByteBuffer.allocateDirect(floats * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
            buffer = b
        }
        return b
    }

    companion object {
        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec3 aPosition;
uniform mat4 uMvp;
void main() {
    gl_Position = uMvp * vec4(aPosition, 1.0);
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
precision mediump float;
uniform vec4 uColor;
out vec4 fragColor;
void main() {
    fragColor = uColor;
}
"""
    }
}
