package com.handart.ar.render

import android.opengl.GLES30
import android.opengl.Matrix
import com.handart.ar.core.Quat
import com.handart.ar.scene.CubeObject

/**
 * Draws [CubeObject]s with a small physically-inspired shading model:
 * hemisphere ambient + key/fill/bounce lights, Blinn-Phong specular, Fresnel rim,
 * and an emissive selection glow. The same program has an "emissive only" mode used
 * by the bloom pass.
 */
class CubeRenderer(private val mesh: CubeMesh) {

    /** Combined view-projection matrix of the current AR camera (world -> clip). */
    val viewProjection = FloatArray(16)

    private var program = 0
    private var uMvp = -1
    private var uModel = -1
    private var uNormalMat = -1
    private var uColor = -1
    private var uGlowColor = -1
    private var uSelected = -1
    private var uTime = -1
    private var uEmissive = -1
    private var uGlow = -1

    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private val rotation = FloatArray(16)
    private val normalMat = FloatArray(9)

    fun create() {
        program = GlUtil.link(VERTEX_SHADER, FRAGMENT_SHADER)
        uMvp = GLES30.glGetUniformLocation(program, "uMvp")
        uModel = GLES30.glGetUniformLocation(program, "uModel")
        uNormalMat = GLES30.glGetUniformLocation(program, "uNormalMat")
        uColor = GLES30.glGetUniformLocation(program, "uColor")
        uGlowColor = GLES30.glGetUniformLocation(program, "uGlowColor")
        uSelected = GLES30.glGetUniformLocation(program, "uSelected")
        uTime = GLES30.glGetUniformLocation(program, "uTime")
        uEmissive = GLES30.glGetUniformLocation(program, "uEmissive")
        uGlow = GLES30.glGetUniformLocation(program, "uGlow")
    }

    /** Installs the ARCore camera matrices for this frame (column-major, OpenGL layout). */
    fun setCamera(view: FloatArray, projection: FloatArray) {
        Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)
    }

    /** Standard opaque pass. Caller must have depth test + back-face culling enabled. */
    fun drawCube(c: CubeObject, timeSec: Float) {
        if (program == 0) return
        buildModel(c, 1f)
        Matrix.multiplyMM(mvp, 0, viewProjection, 0, model, 0)
        c.quat.toMatrix3(normalMat)

        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(uModel, 1, false, model, 0)
        GLES30.glUniformMatrix3fv(uNormalMat, 1, false, normalMat, 0)
        GLES30.glUniform3f(uColor, c.color.x, c.color.y, c.color.z)
        GLES30.glUniform3f(uGlowColor, c.color.x, c.color.y, c.color.z)
        GLES30.glUniform1f(uSelected, c.selectedAmount)
        GLES30.glUniform1f(uTime, timeSec)
        GLES30.glUniform1f(uEmissive, 0f)
        GLES30.glUniform1f(uGlow, 0f)

        GLES30.glBindVertexArray(mesh.vao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, mesh.indexCount, GLES30.GL_UNSIGNED_SHORT, 0)
        GLES30.glBindVertexArray(0)
        GLES30.glUseProgram(0)
    }

    /** Emissive-only draw for the bloom pass. Leaves depth/cull state as it found it. */
    fun drawGlow(c: CubeObject, timeSec: Float, strength: Float) {
        if (program == 0 || strength <= 0.001f) return
        buildModel(c, 1.04f)
        Matrix.multiplyMM(mvp, 0, viewProjection, 0, model, 0)
        c.quat.toMatrix3(normalMat)

        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(uModel, 1, false, model, 0)
        GLES30.glUniformMatrix3fv(uNormalMat, 1, false, normalMat, 0)
        GLES30.glUniform3f(uColor, c.color.x, c.color.y, c.color.z)
        GLES30.glUniform3f(uGlowColor, c.color.x, c.color.y, c.color.z)
        GLES30.glUniform1f(uSelected, c.selectedAmount)
        GLES30.glUniform1f(uTime, timeSec)
        GLES30.glUniform1f(uEmissive, 1f)
        GLES30.glUniform1f(uGlow, strength)

        GLES30.glBindVertexArray(mesh.vao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, mesh.indexCount, GLES30.GL_UNSIGNED_SHORT, 0)
        GLES30.glBindVertexArray(0)
        GLES30.glUseProgram(0)

        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    /** model = T(pos) * R(quat) * S(visualScale * extraScale) */
    private fun buildModel(c: CubeObject, extraScale: Float) {
        val s = c.visualScale() * extraScale
        c.quat.toMatrix(rotation, 0)
        for (i in 0 until 12) model[i] = rotation[i] * s
        model[12] = c.pos.x
        model[13] = c.pos.y
        model[14] = c.pos.z
        model[15] = 1f
    }

    companion object {
        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
uniform mat4 uMvp;
uniform mat4 uModel;
uniform mat3 uNormalMat;
out vec3 vWorldPos;
out vec3 vNormal;
void main() {
    vec4 world = uModel * vec4(aPosition, 1.0);
    vWorldPos = world.xyz;
    vNormal = uNormalMat * aNormal;
    gl_Position = uMvp * vec4(aPosition, 1.0);
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec3 vWorldPos;
in vec3 vNormal;
uniform vec3 uColor;
uniform vec3 uGlowColor;
uniform float uSelected;
uniform float uTime;
uniform float uEmissive;
uniform float uGlow;
out vec4 fragColor;

void main() {
    vec3 N = normalize(vNormal);
    vec3 V = normalize(-vWorldPos);
    float ndv = clamp(dot(N, V), 0.0, 1.0);
    float fres = pow(1.0 - ndv, 3.0);
    float pulse = 0.72 + 0.28 * sin(uTime * 4.5);

    if (uEmissive > 0.5) {
        // Bright-pass used by the bloom pass.
        float e = 0.50 + 1.10 * fres + 0.35 * pulse;
        fragColor = vec4(uGlowColor * e * uGlow, 1.0);
        return;
    }

    vec3 L1 = normalize(vec3(0.45, 0.85, 0.55));
    vec3 L2 = normalize(vec3(-0.65, 0.20, 0.70));
    vec3 L3 = normalize(vec3(0.05, -0.75, 0.45));

    float d1 = max(dot(N, L1), 0.0);
    float d2 = max(dot(N, L2), 0.0);
    float d3 = max(dot(N, L3), 0.0);

    vec3 hemi = mix(vec3(0.16, 0.18, 0.23), vec3(0.52, 0.57, 0.66), N.y * 0.5 + 0.5);
    vec3 base = uColor;

    vec3 col = base * (hemi * 0.95
        + vec3(1.00, 0.96, 0.90) * d1 * 0.95
        + vec3(0.55, 0.68, 0.98) * d2 * 0.34
        + vec3(0.36, 0.33, 0.30) * d3 * 0.20);

    vec3 H1 = normalize(L1 + V);
    float nh = max(dot(N, H1), 0.0);
    float spec = pow(nh, 110.0) * 1.10 + pow(nh, 16.0) * 0.22;
    col += vec3(spec) * (0.55 + 0.45 * uSelected);

    col += mix(base, vec3(1.0), 0.60) * fres * 0.55;

    col += uGlowColor * (fres * 1.60 + 0.10 + 0.08 * pulse) * uSelected;

    col = col / (1.0 + col * 0.10);
    fragColor = vec4(col, 1.0);
}
"""
    }
}
