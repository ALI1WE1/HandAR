#include "handar_mesh.h"

#include <cmath>

namespace handar {
namespace {

constexpr float kPi = 3.14159274101257324219f;  // Math.PI.toFloat()

/**
 * sign(v) * |v|^e, evaluated in double precision and narrowed afterwards so the result
 * matches Kotlin's Float.pow (which is Math.pow(double, double) cast to float) bit for bit.
 */
inline float sgnPow(float value, float exponent) {
    if (value == 0.f) return 0.f;
    const float magnitude = static_cast<float>(
        std::pow(std::fabs(static_cast<double>(value)), static_cast<double>(exponent)));
    return value < 0.f ? -magnitude : magnitude;
}

inline float cosF(float radians) {
    return static_cast<float>(std::cos(static_cast<double>(radians)));
}

inline float sinF(float radians) {
    return static_cast<float>(std::sin(static_cast<double>(radians)));
}

inline float sqrtF(float value) {
    return static_cast<float>(std::sqrt(static_cast<double>(value)));
}

}  // namespace

MeshSizes cubeMeshSizes(int latSegments, int lonSegments) {
    return {(latSegments + 1) * (lonSegments + 1), latSegments * lonSegments * 6};
}

int buildCubeMesh(float eps,
                  int latSegments,
                  int lonSegments,
                  float* vertices,
                  int vertexCapacityFloats,
                  unsigned short* indices,
                  int indexCapacity) {
    if (latSegments < 1 || lonSegments < 1) return -1;
    const MeshSizes sizes = cubeMeshSizes(latSegments, lonSegments);
    if (vertexCapacityFloats < sizes.vertexCount * 8 || indexCapacity < sizes.indexCount) return -1;

    const float normalPower = 2.f / eps - 1.f;

    int w = 0;
    for (int i = 0; i <= latSegments; ++i) {
        const float v = static_cast<float>(i) / static_cast<float>(latSegments);
        const float phi = (v - 0.5f) * kPi;
        const float cp = cosF(phi);
        const float sp = sinF(phi);
        for (int j = 0; j <= lonSegments; ++j) {
            const float u = static_cast<float>(j) / static_cast<float>(lonSegments);
            const float theta = u * 2.f * kPi;
            const float ct = cosF(theta);
            const float st = sinF(theta);

            const float x = 0.5f * sgnPow(cp, eps) * sgnPow(ct, eps);
            const float y = 0.5f * sgnPow(sp, eps);
            const float z = 0.5f * sgnPow(cp, eps) * sgnPow(st, eps);

            float nx = sgnPow(x, normalPower);
            float ny = sgnPow(y, normalPower);
            float nz = sgnPow(z, normalPower);
            const float len = sqrtF(nx * nx + ny * ny + nz * nz);
            if (len > 1e-8f) {
                nx /= len;
                ny /= len;
                nz /= len;
            } else {
                nx = 0.f;
                ny = 1.f;
                nz = 0.f;
            }

            vertices[w++] = x;
            vertices[w++] = y;
            vertices[w++] = z;
            vertices[w++] = nx;
            vertices[w++] = ny;
            vertices[w++] = nz;
            vertices[w++] = u;
            vertices[w++] = v;
        }
    }

    int k = 0;
    for (int i = 0; i < latSegments; ++i) {
        for (int j = 0; j < lonSegments; ++j) {
            const int a = i * (lonSegments + 1) + j;
            const int b = a + (lonSegments + 1);
            // Counter-clockwise winding when seen from outside.
            indices[k++] = static_cast<unsigned short>(a);
            indices[k++] = static_cast<unsigned short>(b);
            indices[k++] = static_cast<unsigned short>(a + 1);
            indices[k++] = static_cast<unsigned short>(b);
            indices[k++] = static_cast<unsigned short>(b + 1);
            indices[k++] = static_cast<unsigned short>(a + 1);
        }
    }
    return k;
}

}  // namespace handar
