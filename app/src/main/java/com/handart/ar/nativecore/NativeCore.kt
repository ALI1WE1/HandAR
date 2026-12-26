package com.handart.ar.nativecore

import java.nio.ByteBuffer

/**
 * JNI bridge to `libhandar_native.so` (see `app/src/main/cpp`).
 *
 * The native library owns the two hot numeric kernels of the app:
 *
 *  - **physics** – one call advances every cube in the scene (gravity, bounce, drag, world
 *    bounds, quaternion integration, cube/cube collisions) on a packed float buffer;
 *  - **mesh** – builds the procedural superellipsoid "squircle" cube once at GL start-up;
 *  - **camera** – converts each ARCore YUV_420_888 frame to RGBA before MediaPipe sees it.
 *
 * The library is compiled by the NDK for every ABI in the APK. On a plain JVM (unit tests)
 * `System.loadLibrary` fails and [available] stays `false`; callers then use the Kotlin
 * reference implementations, which are verified to produce the same numbers.
 */
object NativeCore {

    private const val LIBRARY = "handar_native"

    /** True when the native library is loaded and the `external` functions can be called. */
    val available: Boolean = try {
        System.loadLibrary(LIBRARY)
        true
    } catch (t: Throwable) {
        // UnsatisfiedLinkError on the JVM, SecurityException on a locked-down device.
        false
    }

    /**
     * Advances the rigid-body simulation in place.
     *
     * [state] holds [count] cubes of [PHYSICS_STRIDE] floats each:
     * `px, py, pz, vx, vy, vz, wx, wy, wz, qx, qy, qz, qw, half, radius, flags`.
     * [heldIndex] is the cube carried by a hand (or -1). [params] has [PHYSICS_PARAM_COUNT]
     * entries laid out as in `handar_physics.h`.
     */
    external fun nativePhysicsStep(
        state: FloatArray,
        count: Int,
        heldIndex: Int,
        dt: Float,
        params: FloatArray
    )

    /**
     * Fills [vertices] (8 floats per vertex: position, normal, uv) and [indices] with the
     * superellipsoid cube mesh. Returns the number of indices written.
     */
    external fun nativeFillCubeMesh(
        eps: Float,
        latSegments: Int,
        lonSegments: Int,
        vertices: FloatArray,
        indices: ShortArray
    ): Int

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

    /** Floats per cube in the physics state buffer (`kCubeStride` in C++). */
    const val PHYSICS_STRIDE = 16

    /** Entries in the physics parameter buffer (`kPhysicsParamCount` in C++). */
    const val PHYSICS_PARAM_COUNT = 10

    /** Cube is held by a hand: not integrated, but still an immovable collider. */
    const val FLAG_HELD = 1

    /** Cube is dying or still spawning: excluded from integration and collisions. */
    const val FLAG_INACTIVE = 2

    /** Vertex count generated for a tessellation (must match `cubeMeshSizes` in C++). */
    fun cubeMeshVertexCount(latSegments: Int, lonSegments: Int): Int =
        (latSegments + 1) * (lonSegments + 1)

    /** Index count generated for a tessellation. */
    fun cubeMeshIndexCount(latSegments: Int, lonSegments: Int): Int =
        latSegments * lonSegments * 6
}
