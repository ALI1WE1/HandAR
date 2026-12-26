package com.handart.ar.render

import android.opengl.GLES30
import com.handart.ar.nativecore.NativeCore
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Procedural "squircle" cube: a superellipsoid with a high exponent.
 * It looks like a real cube but with softly bevelled edges, which catches specular
 * highlights and gives the premium "Vision Pro" glass-hardware feel.
 *
 * The mesh is generated once and reused for every object. Edge length is exactly 1.0
 * (from -0.5 to +0.5), so scaling by the cube's world size is a simple multiply.
 *
 * Geometry generation lives in the C++ core (`libhandar_native.so`, `handar_mesh.cpp`).
 * The Kotlin generator below is the fallback for hosts without the native library and is
 * pinned to the same golden vertices in `app/src/test/resources/mesh_golden.txt`.
 */
class CubeMesh {

    var vao = 0
        private set
    var indexCount = 0
        private set

    private var vbo = 0
    private var ibo = 0

    /** "native" on a device, "kotlin" on a plain JVM. */
    var backend: String = "kotlin"
        private set

    fun build() {
        val eps = 0.22f                    // smaller = boxier
        val latSegments = 32
        val lonSegments = 56

        val vertices = FloatArray(NativeCore.cubeMeshVertexCount(latSegments, lonSegments) * 8)
        val indices = ShortArray(NativeCore.cubeMeshIndexCount(latSegments, lonSegments))

        val written = if (NativeCore.available) {
            backend = "native"
            NativeCore.nativeFillCubeMesh(eps, latSegments, lonSegments, vertices, indices)
        } else {
            backend = "kotlin"
            fillKotlin(eps, latSegments, lonSegments, vertices, indices)
        }
        check(written == indices.size) { "cube mesh generation failed ($written/${indices.size})" }
        indexCount = written

        val vaoIds = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoIds, 0)
        vao = vaoIds[0]
        val bufIds = IntArray(2)
        GLES30.glGenBuffers(2, bufIds, 0)
        vbo = bufIds[0]
        ibo = bufIds[1]

        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices.size * 4, GlUtil.floatBuffer(vertices), GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.size * 2, GlUtil.shortBuffer(indices), GLES30.GL_STATIC_DRAW)

        val stride = 8 * 4
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 3 * 4)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, stride, 6 * 4)

        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    /**
     * Pure Kotlin reference generator, mirroring `buildCubeMesh` in `handar_mesh.cpp`.
     * Returns the number of indices written.
     */
    internal fun fillKotlin(eps: Float, latSegments: Int, lonSegments: Int, data: FloatArray, indices: ShortArray): Int {
        val normalPower = 2f / eps - 1f
        var w = 0
        for (i in 0..latSegments) {
            val v = i.toFloat() / latSegments
            val phi = (v - 0.5f) * Math.PI.toFloat()
            val cp = cos(phi)
            val sp = sin(phi)
            for (j in 0..lonSegments) {
                val u = j.toFloat() / lonSegments
                val theta = u * 2f * Math.PI.toFloat()
                val ct = cos(theta)
                val st = sin(theta)

                val x = 0.5f * sgnPow(cp, eps) * sgnPow(ct, eps)
                val y = 0.5f * sgnPow(sp, eps)
                val z = 0.5f * sgnPow(cp, eps) * sgnPow(st, eps)

                var nx = sgnPow(x, normalPower)
                var ny = sgnPow(y, normalPower)
                var nz = sgnPow(z, normalPower)
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                if (len > 1e-8f) {
                    nx /= len; ny /= len; nz /= len
                } else {
                    nx = 0f; ny = 1f; nz = 0f
                }

                data[w++] = x; data[w++] = y; data[w++] = z
                data[w++] = nx; data[w++] = ny; data[w++] = nz
                data[w++] = u; data[w++] = v
            }
        }

        var k = 0
        for (i in 0 until latSegments) {
            for (j in 0 until lonSegments) {
                val a = i * (lonSegments + 1) + j
                val b = a + (lonSegments + 1)
                // Counter-clockwise winding when seen from outside.
                indices[k++] = a.toShort()
                indices[k++] = b.toShort()
                indices[k++] = (a + 1).toShort()
                indices[k++] = b.toShort()
                indices[k++] = (b + 1).toShort()
                indices[k++] = (a + 1).toShort()
            }
        }
        return k
    }

    private fun sgnPow(value: Float, exponent: Float): Float {
        if (value == 0f) return 0f
        return sign(value) * abs(value).pow(exponent)
    }
}
