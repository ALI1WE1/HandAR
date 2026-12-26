// Small dependency-free vector/quaternion helpers shared by the native core.
// Layout is plain floats so the same data can be handed to Kotlin without conversion.
#pragma once

#include <cmath>

namespace handar {

struct Vec3 {
    float x = 0.f, y = 0.f, z = 0.f;
};

struct Quat {
    float x = 0.f, y = 0.f, z = 0.f, w = 1.f;
};

inline float clampf(float v, float lo, float hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

inline float lengthSq(const Vec3& v) {
    return v.x * v.x + v.y * v.y + v.z * v.z;
}

inline float length(const Vec3& v) {
    return std::sqrt(lengthSq(v));
}

inline Quat quatNormalize(Quat q) {
    const float l = std::sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w);
    if (l > 1e-8f) {
        q.x /= l;
        q.y /= l;
        q.z /= l;
        q.w /= l;
    } else {
        q.x = 0.f;
        q.y = 0.f;
        q.z = 0.f;
        q.w = 1.f;
    }
    return q;
}

/** q * o (Hamilton product). */
inline Quat quatMul(const Quat& q, const Quat& o) {
    return {
        q.w * o.x + q.x * o.w + q.y * o.z - q.z * o.y,
        q.w * o.y - q.x * o.z + q.y * o.w + q.z * o.x,
        q.w * o.z + q.x * o.y - q.y * o.x + q.z * o.w,
        q.w * o.w - q.x * o.x - q.y * o.y - q.z * o.z
    };
}

inline Quat quatConjugate(const Quat& q) {
    return {-q.x, -q.y, -q.z, q.w};
}

}  // namespace handar
