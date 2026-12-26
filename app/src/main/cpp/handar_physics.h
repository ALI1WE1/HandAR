// Rigid-body step for the AR cubes: gravity, floor bounce, drag, world bounds,
// quaternion integration and sphere-approximated cube/cube collisions.
//
// The whole scene is passed as one flat float buffer ("structure of arrays of cubes"):
//   per cube, 16 floats:
//     [0..2]  position        [3..5]  linear velocity      [6..8]  angular velocity
//     [9..12] quaternion (x,y,z,w)                          [13]    half extent
//     [14]    bounding radius  [15]   flags (see CubeFlags)
// The step mutates the buffer in place, so a frame costs exactly one JNI call.
#pragma once

namespace handar {

constexpr int kCubeStride = 16;
constexpr int kPhysicsParamCount = 10;

/** Indices into the parameter buffer. */
enum PhysicsParam {
    kParamGravity = 0,
    kParamRestitution = 1,
    kParamLinearDamping = 2,
    kParamAngularDamping = 3,
    kParamGroundY = 4,
    kParamWorldXLimit = 5,
    kParamWorldYLimit = 6,
    kParamWorldZNear = 7,
    kParamWorldZFar = 8,
    kParamCollisionRestitution = 9
};

/** Per-cube flags stored in state[15]. */
enum CubeFlags {
    /** Held by a hand: not integrated, but acts as an immovable collider. */
    kFlagHeld = 1,
    /** Dying or still spawning: excluded from both integration and collisions. */
    kFlagInactive = 2
};

/** Advances the simulation by dt seconds. heldIndex is -1 when no cube is held. */
void physicsStep(float* state, int count, int heldIndex, float dt, const float* params);

}  // namespace handar
