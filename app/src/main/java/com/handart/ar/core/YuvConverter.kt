package com.handart.ar.core

import java.nio.ByteBuffer

/**
 * Pure-Kotlin YUV_420_888 (BT.601 limited range) -> RGBA8888 conversion.
 *
 * This is the reference implementation / JVM fallback for `yuvToRgba` in
 * `app/src/main/cpp/handar_yuv.cpp`; both are pinned to the same test vector
 * (`YuvConverterTest` and `host_test.cpp`).
 */
object YuvConverter {

    fun convertToRgba(
        y: ByteBuffer,
        yOffset: Int,
        yRowStride: Int,
        yPixelStride: Int,
        u: ByteBuffer,
        uOffset: Int,
        uRowStride: Int,
        uPixelStride: Int,
        v: ByteBuffer,
        vOffset: Int,
        vRowStride: Int,
        vPixelStride: Int,
        width: Int,
        height: Int,
        out: ByteBuffer,
        outRowStride: Int
    ) {
        for (row in 0 until height) {
            val yRow = yOffset + row * yRowStride
            val uRow = uOffset + (row shr 1) * uRowStride
            val vRow = vOffset + (row shr 1) * vRowStride
            val outRow = row * outRowStride
            for (col in 0 until width) {
                val yv = y.get(yRow + col * yPixelStride).toInt() and 0xFF
                val uv = u.get(uRow + (col shr 1) * uPixelStride).toInt() and 0xFF
                val vv = v.get(vRow + (col shr 1) * vPixelStride).toInt() and 0xFF
                val c = yv - 16
                val d = uv - 128
                val e = vv - 128
                val o = outRow + col * 4
                out.put(o, clampByte((298 * c + 409 * e + 128) shr 8))
                out.put(o + 1, clampByte((298 * c - 100 * d - 208 * e + 128) shr 8))
                out.put(o + 2, clampByte((298 * c + 516 * d + 128) shr 8))
                out.put(o + 3, 255.toByte())
            }
        }
    }

    private fun clampByte(value: Int): Byte = value.coerceIn(0, 255).toByte()
}
