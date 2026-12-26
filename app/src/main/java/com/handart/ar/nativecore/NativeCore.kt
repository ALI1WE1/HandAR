package com.handart.ar.nativecore

import java.nio.ByteBuffer

/**
 * JNI bridge to `libhandar_native.so` (see `app/src/main/cpp`).
 *
 * The native library owns one hot kernel: converting every analysed camera frame from
 * YUV_420_888 to RGBA before MediaPipe sees it. On a plain JVM (unit tests)
 * `System.loadLibrary` fails and [available] stays `false`; callers then use the Kotlin
 * reference implementation, which is verified to produce the same bytes.
 */
object NativeCore {

    private const val LIBRARY = "handar_native"

    /** True when the native library is loaded and the `external` function can be called. */
    val available: Boolean = try {
        System.loadLibrary(LIBRARY)
        true
    } catch (t: Throwable) {
        // UnsatisfiedLinkError on the JVM, SecurityException on a locked-down device.
        false
    }

    /**
     * Converts one YUV_420_888 camera image (direct plane buffers) to RGBA8888.
     * Each plane buffer is passed with the offset of its first sample ([yOffset], [uOffset],
     * [vOffset]); pixel strides are 1 for planar and 2 for interleaved chroma; [outBuffer]
     * is a direct buffer of at least [height] * [outRowStride] bytes.
     */
    external fun nativeYuvToRgba(
        yBuffer: ByteBuffer,
        yOffset: Int,
        yRowStride: Int,
        yPixelStride: Int,
        uBuffer: ByteBuffer,
        uOffset: Int,
        uRowStride: Int,
        uPixelStride: Int,
        vBuffer: ByteBuffer,
        vOffset: Int,
        vRowStride: Int,
        vPixelStride: Int,
        width: Int,
        height: Int,
        outBuffer: ByteBuffer,
        outRowStride: Int
    )
}
