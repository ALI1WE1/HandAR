package com.handart.ar.render

import android.opengl.GLES30
import android.opengl.Matrix
import com.handart.ar.core.AppConfig
import com.handart.ar.scene.CubeObject
import kotlin.math.exp
import kotlin.math.max

/**
 * Soft contact shadows on an invisible "floor" plane. Each cube draws a radial-gradient
 * quad on the ground; it grows and fades with height, which sells the 3D placement.
 */
class ShadowRenderer {

    private var program = 0
    private var vao = 0
    private var vbo = 0
    private var uMvp = -1
    private var uAlpha = -1

    private val model = FloatArray(16)
    private val mvp = FloatArray(16)

    fun create() {
        program = GlUtil.link(VERTEX_SHADER, FRAGMENT_SHADER)
        uMvp = GLES30.glGetUniformLocation(program, "uMvp")
        uAlpha = GLES30.glGetUniformLocation(program, "uAlpha")

        // Unit quad on the XZ plane, y = 0. uv = (0..1)
        val quad = floatArrayOf(
            -1f, 0f, -1f, 0f, 0f,
            1f, 0f, -1f, 1f, 0f,
            -1f, 0f, 1f, 0f, 1f,
            1f, 0f, 1f, 1f, 1f
        )
        val vaoIds = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoIds, 0)
        vao = vaoIds[0]
        val vboIds = IntArray(1)
        GLES30.glGenBuffers(1, vboIds, 0)
        vbo = vboIds[0]
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.size * 4, GlUtil.floatBuffer(quad), GLES30.GL_STATIC_DRAW)
        val stride = 5 * 4
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, stride, 3 * 4)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    fun begin(projection: FloatArray) {
        this.projection = projection
        if (program == 0) return
        GLES30.glUseProgram(program)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glBindVertexArray(vao)
    }

    fun draw(c: CubeObject) {
        if (program == 0) return
        val floor = AppConfig.GROUND_Y
        val height = max(0f, c.pos.y - floor - c.half)
        if (height > 3.0f) return

        val base = c.half * 2f
        val spread = 1f + height * 0.55f
        val s = base * spread * 1.25f

        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, c.pos.x, floor + 0.004f, c.pos.z)
        Matrix.scaleM(model, 0, s, 1f, s)
        Matrix.multiplyMM(mvp, 0, projection, 0, model, 0)

        val alpha = (0.52f * exp(-height * 1.15f)).coerceIn(0f, 0.55f) *
            c.spawnEase().coerceIn(0f, 1f) * c.dieEase()

        GLES30.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
        GLES30.glUniform1f(uAlpha, alpha)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    fun end() {
        GLES30.glBindVertexArray(0)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glUseProgram(0)
    }

    private var projection: FloatArray = FloatArray(16)

    companion object {
        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec2 aUv;
uniform mat4 uMvp;
out vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = uMvp * vec4(aPosition, 1.0);
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform float uAlpha;
out vec4 fragColor;
void main() {
    vec2 d = vUv * 2.0 - 1.0;
    float r = length(d);
    float a = smoothstep(1.0, 0.15, r);
    a = a * a;
    fragColor = vec4(0.0, 0.0, 0.015, a * uAlpha);
}
"""
    }
}
