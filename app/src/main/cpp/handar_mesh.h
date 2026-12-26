// Procedural "squircle" cube: a superellipsoid with a high exponent.
// Produces interleaved vertices (position 3, normal 3, uv 2) and 16-bit indices,
// exactly like the Kotlin fallback in CubeMesh.kt so either path can feed the GL buffers.
#pragma once

namespace handar {

struct MeshSizes {
    int vertexCount;
    int indexCount;
};

/** Number of vertices / indices generated for the given tessellation. */
MeshSizes cubeMeshSizes(int latSegments, int lonSegments);

/**
 * Fills caller-provided buffers. Returns the number of indices written, or -1 when a buffer
 * is too small. Vertices are 8 floats each; edge length is exactly 1.0 (-0.5 .. +0.5).
 */
int buildCubeMesh(float eps,
                  int latSegments,
                  int lonSegments,
                  float* vertices,
                  int vertexCapacityFloats,
                  unsigned short* indices,
                  int indexCapacity);

}  // namespace handar
