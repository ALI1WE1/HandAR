package com.handart.ar.scene

import com.handart.ar.core.AppConfig
import com.handart.ar.nativecore.NativeCore
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Rigid-body step for every cube in the scene.
 *
 * On a device the work is done by the C++ core (`libhandar_native.so`): the cubes are packed
 * into one flat float buffer, a single JNI call advances the whole simulation, and the result
 * is written back. When the native library is unavailable (plain JVM unit tests) the Kotlin
 * reference implementation below runs instead. Both paths are pinned to the same golden
 * vectors in `app/src/test/resources/physics_golden.txt`.
 */
class PhysicsSolver(
    private val gravity: Float = AppConfig.GRAVITY,
    private val restitution: Float = AppConfig.RESTITUTION,
    private val linearDamping: Float = AppConfig.LINEAR_DAMPING,
    private val angularDamping: Float = AppConfig.ANGULAR_DAMPING,
    private val groundY: Float = AppConfig.GROUND_Y,
    private val worldXLimit: Float = AppConfig.WORLD_X_LIMIT,
    private val worldYLimit: Float = AppConfig.WORLD_Y_LIMIT,
    private val worldZNear: Float = AppConfig.WORLD_Z_NEAR,
    private val worldZFar: Float = AppConfig.WORLD_Z_FAR,
    private val collisionRestitution: Float = AppConfig.COLLISION_RESTITUTION
) {

    /** "native" on a device, "kotlin" on a plain JVM. */
    val backend: String
        get() = if (NativeCore.available) "native" else "kotlin"

    private val state = FloatArray(AppConfig.MAX_CUBES * NativeCore.PHYSICS_STRIDE)

    /** Number of cubes in the last [pack] call. */
    private var lastCount = 0

    private val params = floatArrayOf(
        gravity,
        restitution,
        linearDamping,
        angularDamping,
        groundY,
        worldXLimit,
        worldYLimit,
        worldZNear,
        worldZFar,
        collisionRestitution
    )

    /** Advances the simulation by [dt] seconds. [held] is the cube carried by a hand, if any. */
    fun step(cubes: MutableList<CubeObject>, held: CubeObject?, dt: Float) {
        if (NativeCore.available && cubes.size <= AppConfig.MAX_CUBES) {
            stepNative(cubes, held, dt)
        } else {
            stepKotlin(cubes, held, dt)
        }
    }

    // ================================================================= native path

    private fun stepNative(cubes: MutableList<CubeObject>, held: CubeObject?, dt: Float) {
        val heldIndex = pack(cubes, held)
        NativeCore.nativePhysicsStep(state, cubes.size, heldIndex, dt, params)
        unpack(cubes)
    }

    /**
     * Copies the cubes into [state] (16 floats each) and returns the index of the held cube,
     * or -1. Cubes are flagged so the C++ step can skip what Kotlin would skip.
     */
    internal fun pack(cubes: List<CubeObject>, held: CubeObject?): Int {
        var heldIndex = -1
        for (i in cubes.indices) {
            val c = cubes[i]
            val o = i * NativeCore.PHYSICS_STRIDE
            state[o + 0] = c.pos.x
            state[o + 1] = c.pos.y
            state[o + 2] = c.pos.z
            state[o + 3] = c.vel.x
            state[o + 4] = c.vel.y
            state[o + 5] = c.vel.z
            state[o + 6] = c.angVel.x
            state[o + 7] = c.angVel.y
            state[o + 8] = c.angVel.z
            state[o + 9] = c.quat.x
            state[o + 10] = c.quat.y
            state[o + 11] = c.quat.z
            state[o + 12] = c.quat.w
            state[o + 13] = c.half
            state[o + 14] = c.radius
            state[o + 15] = when {
                c === held -> {
                    heldIndex = i
                    NativeCore.FLAG_HELD.toFloat()
                }
                c.dying || c.spawnT < 1f -> NativeCore.FLAG_INACTIVE.toFloat()
                else -> 0f
            }
        }
        lastCount = cubes.size
        return heldIndex
    }

    /** Writes the packed buffer back into the cubes (position, velocity, spin and rotation). */
    internal fun unpack(cubes: MutableList<CubeObject>) {
        for (i in cubes.indices) {
            val c = cubes[i]
            val o = i * NativeCore.PHYSICS_STRIDE
            c.pos.x = state[o + 0]
            c.pos.y = state[o + 1]
            c.pos.z = state[o + 2]
            c.vel.x = state[o + 3]
            c.vel.y = state[o + 4]
            c.vel.z = state[o + 5]
            c.angVel.x = state[o + 6]
            c.angVel.y = state[o + 7]
            c.angVel.z = state[o + 8]
            c.quat.x = state[o + 9]
            c.quat.y = state[o + 10]
            c.quat.z = state[o + 11]
            c.quat.w = state[o + 12]
        }
    }

    /** Copy of the packed buffer from the most recent [pack]/[step] call (for tests). */
    internal fun packedState(): FloatArray = state.copyOf(lastCount * NativeCore.PHYSICS_STRIDE)

    // ============================================== Kotlin reference implementation

    /**
     * Pure Kotlin equivalent of `physicsStep` in `handar_physics.cpp`. Kept in the project as
     * the readable reference and as the fallback for hosts without the native library.
     */
    internal fun stepKotlin(cubes: MutableList<CubeObject>, held: CubeObject?, dt: Float) {
        val floor = groundY
        val drag = exp(-linearDamping * dt)
        val angDrag = exp(-angularDamping * dt)
        val contactFriction = exp(-dt * 6f)

        for (i in cubes.indices) {
            val c = cubes[i]
            if (c === held || c.dying || c.spawnT < 1f) continue

            c.vel.y += gravity * dt
            c.vel.x *= drag
            c.vel.z *= drag

            c.pos.x += c.vel.x * dt
            c.pos.y += c.vel.y * dt
            c.pos.z += c.vel.z * dt

            integrateRotation(c, dt)

            val floorY = floor + c.half
            if (c.pos.y < floorY) {
                c.pos.y = floorY
                if (c.vel.y < 0f) {
                    c.vel.y = if (c.vel.y < -1.0f) -c.vel.y * restitution else 0f
                }
                c.vel.x *= contactFriction
                c.vel.z *= contactFriction
                val spinFriction = exp(-dt * 4f)
                c.angVel.x *= spinFriction
                c.angVel.y *= spinFriction
                c.angVel.z *= spinFriction
                if (c.vel.lengthSq() < 0.0025f && abs(c.vel.y) < 0.05f) {
                    c.vel.set(0f, 0f, 0f)
                    c.angVel.set(0f, 0f, 0f)
                }
            }

            c.angVel.x *= angDrag
            c.angVel.y *= angDrag
            c.angVel.z *= angDrag

            // soft world bounds so cubes never get lost
            if (c.pos.x > worldXLimit) {
                c.pos.x = worldXLimit; c.vel.x = -abs(c.vel.x) * 0.45f
            } else if (c.pos.x < -worldXLimit) {
                c.pos.x = -worldXLimit; c.vel.x = abs(c.vel.x) * 0.45f
            }
            if (c.pos.y > worldYLimit) {
                c.pos.y = worldYLimit; c.vel.y = -abs(c.vel.y) * 0.4f
            }
            if (c.pos.z < worldZFar) {
                c.pos.z = worldZFar; c.vel.z = abs(c.vel.z) * 0.4f
            } else if (c.pos.z > worldZNear) {
                c.pos.z = worldZNear; c.vel.z = -abs(c.vel.z) * 0.5f
            }
        }
        resolveCollisionsKotlin(cubes, held)
    }

    private fun integrateRotation(c: CubeObject, dt: Float) {
        val w = c.angVel
        if (w.lengthSq() < 1e-6f) return
        val qx = c.quat.x; val qy = c.quat.y; val qz = c.quat.z; val qw = c.quat.w
        val dx = w.x * qw + w.y * qz - w.z * qy
        val dy = w.y * qw + w.z * qx - w.x * qz
        val dz = w.z * qw + w.x * qy - w.y * qx
        val dw = -(w.x * qx + w.y * qy + w.z * qz)
        c.quat.x = qx + 0.5f * dt * dx
        c.quat.y = qy + 0.5f * dt * dy
        c.quat.z = qz + 0.5f * dt * dz
        c.quat.w = qw + 0.5f * dt * dw
        c.quat.normalize()
    }

    /** Sphere-approximated cube/cube collisions with positional correction and impulses. */
    private fun resolveCollisionsKotlin(cubes: List<CubeObject>, held: CubeObject?) {
        val n = cubes.size
        for (i in 0 until n) {
            val a = cubes[i]
            if (a.dying || a.spawnT < 1f) continue
            for (j in i + 1 until n) {
                val b = cubes[j]
                if (b.dying || b.spawnT < 1f) continue
                val dx = b.pos.x - a.pos.x
                val dy = b.pos.y - a.pos.y
                val dz = b.pos.z - a.pos.z
                val minDist = a.radius + b.radius
                val distSq = dx * dx + dy * dy + dz * dz
                if (distSq >= minDist * minDist || distSq < 1e-8f) continue

                val dist = sqrt(distSq)
                val nx = dx / dist
                val ny = dy / dist
                val nz = dz / dist
                val overlap = minDist - dist

                val aHeld = a === held
                val bHeld = b === held
                if (aHeld && bHeld) continue

                if (aHeld) {
                    b.pos.x += nx * overlap; b.pos.y += ny * overlap; b.pos.z += nz * overlap
                } else if (bHeld) {
                    a.pos.x -= nx * overlap; a.pos.y -= ny * overlap; a.pos.z -= nz * overlap
                } else {
                    val half = overlap * 0.5f
                    a.pos.x -= nx * half; a.pos.y -= ny * half; a.pos.z -= nz * half
                    b.pos.x += nx * half; b.pos.y += ny * half; b.pos.z += nz * half
                }

                val rvx = b.vel.x - a.vel.x
                val rvy = b.vel.y - a.vel.y
                val rvz = b.vel.z - a.vel.z
                val vn = rvx * nx + rvy * ny + rvz * nz
                if (vn < 0f) {
                    val invA = if (aHeld) 0f else 1f
                    val invB = if (bHeld) 0f else 1f
                    val invSum = invA + invB
                    if (invSum > 0f) {
                        val jImp = -(1f + collisionRestitution) * vn / invSum
                        a.vel.x -= nx * jImp * invA
                        a.vel.y -= ny * jImp * invA
                        a.vel.z -= nz * jImp * invA
                        b.vel.x += nx * jImp * invB
                        b.vel.y += ny * jImp * invB
                        b.vel.z += nz * jImp * invB
                    }
                }
            }
        }
    }

    companion object {
        /**
         * Solver tuned for AR: no gravity and no floor, so a cube stays exactly where it was
         * placed in the room; stronger damping makes a thrown cube glide briefly and stop.
         */
        fun forAr(): PhysicsSolver = PhysicsSolver(
            gravity = AppConfig.AR_GRAVITY,
            groundY = AppConfig.AR_GROUND_Y,
            linearDamping = AppConfig.AR_LINEAR_DAMPING,
            angularDamping = AppConfig.AR_ANGULAR_DAMPING,
            worldXLimit = AppConfig.AR_WORLD_LIMIT,
            worldYLimit = AppConfig.AR_WORLD_LIMIT,
            worldZNear = AppConfig.AR_WORLD_LIMIT,
            worldZFar = -AppConfig.AR_WORLD_LIMIT
        )
    }

}
