package com.handart.ar

import com.handart.ar.core.YuvConverter
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

/**
 * Pins the Kotlin YUV_420_888 -> RGBA fallback to the reference vector that
 * `host_test.cpp` also checks against the C++ core (`handar_yuv.cpp`).
 */
class YuvConverterTest {

    @Test
    fun yuv420ToRgba_matchesReferenceVector() {
        val w = 4
        val h = 2
        val y = bytes(16, 128, 235, 64, 100, 150, 50, 200)
        // semi-planar chroma: pixel stride 2, row stride 4; each plane starts at its own
        // first sample (Android hands the V plane an offset into the interleaved buffer)
        val u = bytes(128, 0, 200, 0)
        val v = bytes(128, 0, 60, 0)
        val out = ByteBuffer.allocateDirect(w * h * 4)
        YuvConverter.convertToRgba(
            ByteBuffer.wrap(y), 0, 4, 1,
            ByteBuffer.wrap(u), 0, 4, 2,
            ByteBuffer.wrap(v), 0, 4, 2,
            w, h, out, w * 4
        )
        val expected = intArrayOf(
            0, 0, 0, 255, 130, 130, 130, 255, 146, 255, 255, 255, 0, 83, 201, 255,
            98, 98, 98, 255, 156, 156, 156, 255, 0, 67, 185, 255, 106, 241, 255, 255
        )
        for (i in expected.indices) {
            assertEquals("byte $i", expected[i], out.get(i).toInt() and 0xFF)
        }
    }

    private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }
}
