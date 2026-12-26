package com.handart.ar.render

import android.opengl.GLES30
import android.util.Log
import kotlin.math.max

/**
 * Lightweight bloom pass: glowing cubes are rendered emissive-only into a half-resolution
 * offscreen buffer, blurred with a separable 9-tap Gaussian and added on top of the scene.
 * Gives selection halos and spawn flashes a soft, real glow.
 */
class GlowRenderer {

    var supported: Boolean = false
        private set

    var enabled: Boolean = true

    private var blurProgram = 0
    private var compositeProgram = 0
    private var quadVao = 0
    private var quadVbo = 0

    private var uBlurTex = -1
    private var uTexel = -1
    private var uDir = -1
    private var uCompTex = -1
    private var uIntensity = -1

    private var fboA = 0
    private var texA = 0
    private var fboB = 0
    private var texB = 0
    private var targetW = 0
    private var targetH = 0

    fun create() {
        // A new GL context invalidates any previous offscreen targets.
        fboA = 0; texA = 0; fboB = 0; texB = 0
        targetW = 0; targetH = 0
        supported = false
        try {
            blurProgram = GlUtil.link(QUAD_VERTEX, BLUR_FRAGMENT)
            compositeProgram = GlUtil.link(QUAD_VERTEX, COMPOSITE_FRAGMENT)
            uBlurTex = GLES30.glGetUniformLocation(blurProgram, "uTexture")
            uTexel = GLES30.glGetUniformLocation(blurProgram, "uTexel")
            uDir = GLES30.glGetUniformLocation(blurProgram, "uDir")
            uCompTex = GLES30.glGetUniformLocation(compositeProgram, "uTexture")
            uIntensity = GLES30.glGetUniformLocation(compositeProgram, "uIntensity")

            val quad = floatArrayOf(
                -1f, -1f, 0f, 0f,
                1f, -1f, 1f, 0f,
                -1f, 1f, 0f, 1f,
                1f, 1f, 1f, 1f
            )
            val vaoIds = IntArray(1)
            GLES30.glGenVertexArrays(1, vaoIds, 0)
            quadVao = vaoIds[0]
            val vboIds = IntArray(1)
            GLES30.glGenBuffers(1, vboIds, 0)
            quadVbo = vboIds[0]
            GLES30.glBindVertexArray(quadVao)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.size * 4, GlUtil.floatBuffer(quad), GLES30.GL_STATIC_DRAW)
            val stride = 4 * 4
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, stride, 0)
            GLES30.glEnableVertexAttribArray(1)
            GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, stride, 2 * 4)
            GLES30.glBindVertexArray(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        } catch (t: Throwable) {
            Log.w(TAG, "Bloom disabled: ${t.message}")
            supported = false
        }
    }

    fun resize(viewWidth: Int, viewHeight: Int) {
        val w = max(1, viewWidth / 2)
        val h = max(1, viewHeight / 2)
        if (w == targetW && h == targetH && fboA != 0) return
        targetW = w
        targetH = h
        releaseTargets()

        val a = createTarget()
        val b = createTarget()
        if (a == null || b == null) {
            supported = false
            return
        }
        fboA = a[0]; texA = a[1]
        fboB = b[0]; texB = b[1]
        supported = true
    }

    private fun createTarget(): IntArray? {
        val tex = IntArray(1)
        GLES30.glGenTextures(1, tex, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0])
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, targetW, targetH, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        val fbo = IntArray(1)
        GLES30.glGenFramebuffers(1, fbo, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex[0], 0)
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            Log.w(TAG, "FBO incomplete: 0x${Integer.toHexString(status)}")
            GLES30.glDeleteFramebuffers(1, fbo, 0)
            GLES30.glDeleteTextures(1, tex, 0)
            return null
        }
        return intArrayOf(fbo[0], tex[0])
    }

    private fun releaseTargets() {
        if (fboA != 0) { GLES30.glDeleteFramebuffers(1, intArrayOf(fboA), 0); fboA = 0 }
        if (fboB != 0) { GLES30.glDeleteFramebuffers(1, intArrayOf(fboB), 0); fboB = 0 }
        if (texA != 0) { GLES30.glDeleteTextures(1, intArrayOf(texA), 0); texA = 0 }
        if (texB != 0) { GLES30.glDeleteTextures(1, intArrayOf(texB), 0); texB = 0 }
    }

    /** Binds the half-res target; draw glowing geometry afterwards. */
    fun begin() {
        if (!enabled || !supported || fboA == 0) return
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboA)
        GLES30.glViewport(0, 0, targetW, targetH)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDepthMask(false)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
    }

    /** Blurs the accumulated glow and composites it additively onto the default framebuffer. */
    fun endAndComposite(viewWidth: Int, viewHeight: Int, intensity: Float) {
        if (!enabled || !supported || fboA == 0) return

        // Horizontal blur: A -> B
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboB)
        GLES30.glViewport(0, 0, targetW, targetH)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        drawBlur(texA, 1f, 0f)

        // Vertical blur: B -> A
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboA)
        drawBlur(texB, 0f, 1f)

        // Additive composite onto the scene
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, viewWidth, viewHeight)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
        GLES30.glUseProgram(compositeProgram)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texA)
        GLES30.glUniform1i(uCompTex, 0)
        GLES30.glUniform1f(uIntensity, intensity)
        GLES30.glBindVertexArray(quadVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
        GLES30.glUseProgram(0)

        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glDepthMask(true)
    }

    private fun drawBlur(texture: Int, dirX: Float, dirY: Float) {
        GLES30.glUseProgram(blurProgram)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glUniform1i(uBlurTex, 0)
        GLES30.glUniform2f(uTexel, 1f / targetW, 1f / targetH)
        GLES30.glUniform2f(uDir, dirX, dirY)
        GLES30.glBindVertexArray(quadVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
        GLES30.glUseProgram(0)
    }

    companion object {
        private const val TAG = "GlowRenderer"

        private const val QUAD_VERTEX = """#version 300 es
layout(location = 0) in vec2 aPosition;
layout(location = 1) in vec2 aTexCoord;
out vec2 vUv;
void main() {
    vUv = aTexCoord;
    gl_Position = vec4(aPosition, 0.0, 1.0);
}
"""

        private const val BLUR_FRAGMENT = """#version 300 es
precision mediump float;
uniform sampler2D uTexture;
uniform vec2 uTexel;
uniform vec2 uDir;
in vec2 vUv;
out vec4 fragColor;
void main() {
    vec2 o = uDir * uTexel;
    vec3 c = texture(uTexture, vUv).rgb * 0.227027;
    c += (texture(uTexture, vUv + o * 1.0).rgb + texture(uTexture, vUv - o * 1.0).rgb) * 0.1945946;
    c += (texture(uTexture, vUv + o * 2.0).rgb + texture(uTexture, vUv - o * 2.0).rgb) * 0.1216216;
    c += (texture(uTexture, vUv + o * 3.0).rgb + texture(uTexture, vUv - o * 3.0).rgb) * 0.054054;
    c += (texture(uTexture, vUv + o * 4.0).rgb + texture(uTexture, vUv - o * 4.0).rgb) * 0.016216;
    fragColor = vec4(c, 1.0);
}
"""

        private const val COMPOSITE_FRAGMENT = """#version 300 es
precision mediump float;
uniform sampler2D uTexture;
uniform float uIntensity;
in vec2 vUv;
out vec4 fragColor;
void main() {
    fragColor = vec4(texture(uTexture, vUv).rgb * uIntensity, 1.0);
}
"""
    }
}
