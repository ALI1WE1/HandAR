#include "handar_physics.h"

#include <cmath>

#include "handar_math.h"

namespace handar {
namespace {

// Kotlin's Float.exp()/sqrt() go through double precision and are narrowed afterwards.
// Doing the same here keeps both implementations bit-identical, which the parity tests rely on.
inline float expF(float x) {
    return static_cast<float>(std::exp(static_cast<double>(x)));
}

inline float sqrtF(float x) {
    return static_cast<float>(std::sqrt(static_cast<double>(x)));
}

inline float absF(float x) {
    return x < 0.f ? -x : x;
}

inline void integrateRotation(float* c, float dt) {
    const float wx = c[6], wy = c[7], wz = c[8];
    if (wx * wx + wy * wy + wz * wz < 1e-6f) return;
    const float qx = c[9], qy = c[10], qz = c[11], qw = c[12];
    const float dx = wx * qw + wy * qz - wz * qy;
    const float dy = wy * qw + wz * qx - wx * qz;
    const float dz = wz * qw + wx * qy - wy * qx;
    const float dw = -(wx * qx + wy * qy + wz * qz);
    const float h = 0.5f * dt;
    Quat q{qx + h * dx, qy + h * dy, qz + h * dz, qw + h * dw};
    q = quatNormalize(q);
    c[9] = q.x;
    c[10] = q.y;
    c[11] = q.z;
    c[12] = q.w;
}

}  // namespace

void physicsStep(float* state, int count, int heldIndex, float dt, const float* params) {
    if (state == nullptr || params == nullptr || count <= 0) return;

    const float gravity = params[kParamGravity];
    const float restitution = params[kParamRestitution];
    const float linearDamping = params[kParamLinearDamping];
    const float angularDamping = params[kParamAngularDamping];
    const float groundY = params[kParamGroundY];
    const float worldXLimit = params[kParamWorldXLimit];
    const float worldYLimit = params[kParamWorldYLimit];
    const float worldZNear = params[kParamWorldZNear];
    const float worldZFar = params[kParamWorldZFar];
    const float collisionRestitution = params[kParamCollisionRestitution];

    const float drag = expF(-(linearDamping * dt));
    const float angDrag = expF(-(angularDamping * dt));
    const float contactFriction = expF(-(dt * 6.f));
    const float spinFriction = expF(-(dt * 4.f));

    // ------------------------------------------------------------- integration
    for (int i = 0; i < count; ++i) {
        float* c = state + i * kCubeStride;
        if ((static_cast<int>(c[15]) & (kFlagHeld | kFlagInactive)) != 0) continue;

        c[4] += gravity * dt;  // vy
        c[3] *= drag;          // vx
        c[5] *= drag;          // vz

        c[0] += c[3] * dt;
        c[1] += c[4] * dt;
        c[2] += c[5] * dt;

        integrateRotation(c, dt);

        const float floorY = groundY + c[13];
        if (c[1] < floorY) {
            c[1] = floorY;
            if (c[4] < 0.f) {
                c[4] = c[4] < -1.f ? -c[4] * restitution : 0.f;
            }
            c[3] *= contactFriction;
            c[5] *= contactFriction;
            c[6] *= spinFriction;
            c[7] *= spinFriction;
            c[8] *= spinFriction;
            const float speedSq = c[3] * c[3] + c[4] * c[4] + c[5] * c[5];
            if (speedSq < 0.0025f && absF(c[4]) < 0.05f) {
                c[3] = 0.f;
                c[4] = 0.f;
                c[5] = 0.f;
                c[6] = 0.f;
                c[7] = 0.f;
                c[8] = 0.f;
            }
        }

        c[6] *= angDrag;
        c[7] *= angDrag;
        c[8] *= angDrag;

        // soft world bounds so cubes never get lost
        if (c[0] > worldXLimit) {
            c[0] = worldXLimit;
            c[3] = -absF(c[3]) * 0.45f;
        } else if (c[0] < -worldXLimit) {
            c[0] = -worldXLimit;
            c[3] = absF(c[3]) * 0.45f;
        }
        if (c[1] > worldYLimit) {
            c[1] = worldYLimit;
            c[4] = -absF(c[4]) * 0.4f;
        }
        if (c[2] < worldZFar) {
            c[2] = worldZFar;
            c[5] = absF(c[5]) * 0.4f;
        } else if (c[2] > worldZNear) {
            c[2] = worldZNear;
            c[5] = -absF(c[5]) * 0.5f;
        }
    }

    // --------------------------------------------------------------- collisions
    for (int i = 0; i < count; ++i) {
        float* a = state + i * kCubeStride;
        if ((static_cast<int>(a[15]) & kFlagInactive) != 0) continue;
        for (int j = i + 1; j < count; ++j) {
            float* b = state + j * kCubeStride;
            if ((static_cast<int>(b[15]) & kFlagInactive) != 0) continue;

            const float dx = b[0] - a[0];
            const float dy = b[1] - a[1];
            const float dz = b[2] - a[2];
            const float minDist = a[14] + b[14];
            const float distSq = dx * dx + dy * dy + dz * dz;
            if (distSq >= minDist * minDist || distSq < 1e-8f) continue;

            const float dist = sqrtF(distSq);
            const float nx = dx / dist;
            const float ny = dy / dist;
            const float nz = dz / dist;
            const float overlap = minDist - dist;

            const bool aHeld = i == heldIndex;
            const bool bHeld = j == heldIndex;
            if (aHeld && bHeld) continue;

            if (aHeld) {
                b[0] += nx * overlap;
                b[1] += ny * overlap;
                b[2] += nz * overlap;
            } else if (bHeld) {
                a[0] -= nx * overlap;
                a[1] -= ny * overlap;
                a[2] -= nz * overlap;
            } else {
                const float half = overlap * 0.5f;
                a[0] -= nx * half;
                a[1] -= ny * half;
                a[2] -= nz * half;
                b[0] += nx * half;
                b[1] += ny * half;
                b[2] += nz * half;
            }

            const float rvx = b[3] - a[3];
            const float rvy = b[4] - a[4];
            const float rvz = b[5] - a[5];
            const float vn = rvx * nx + rvy * ny + rvz * nz;
            if (vn < 0.f) {
                const float invA = aHeld ? 0.f : 1.f;
                const float invB = bHeld ? 0.f : 1.f;
                const float invSum = invA + invB;
                if (invSum > 0.f) {
                    const float impulse = -(1.f + collisionRestitution) * vn / invSum;
                    a[3] -= nx * impulse * invA;
                    a[4] -= ny * impulse * invA;
                    a[5] -= nz * impulse * invA;
                    b[3] += nx * impulse * invB;
                    b[4] += ny * impulse * invB;
                    b[5] += nz * impulse * invB;
                }
            }
        }
    }
}

}  // namespace handar
