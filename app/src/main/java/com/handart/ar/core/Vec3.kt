package com.handart.ar.core

import kotlin.math.sqrt

/** Minimal mutable 3D vector (avoids per-frame allocations in the simulation loop). */
class Vec3(var x: Float = 0f, var y: Float = 0f, var z: Float = 0f) {

    fun set(x: Float, y: Float, z: Float): Vec3 {
        this.x = x; this.y = y; this.z = z
        return this
    }

    fun set(o: Vec3): Vec3 = set(o.x, o.y, o.z)

    fun copy(): Vec3 = Vec3(x, y, z)

    operator fun plus(o: Vec3): Vec3 = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3): Vec3 = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float): Vec3 = Vec3(x * s, y * s, z * s)
    operator fun unaryMinus(): Vec3 = Vec3(-x, -y, -z)

    fun addScaled(o: Vec3, s: Float) {
        x += o.x * s; y += o.y * s; z += o.z * s
    }

    fun scale(s: Float) {
        x *= s; y *= s; z *= s
    }

    fun dot(o: Vec3): Float = x * o.x + y * o.y + z * o.z

    fun cross(o: Vec3): Vec3 = Vec3(
        y * o.z - z * o.y,
        z * o.x - x * o.z,
        x * o.y - y * o.x
    )

    fun length(): Float = sqrt(x * x + y * y + z * z)

    fun lengthSq(): Float = x * x + y * y + z * z

    fun normalize(): Vec3 {
        val l = length()
        if (l > 1e-6f) { x /= l; y /= l; z /= l }
        return this
    }

    fun normalized(): Vec3 = copy().normalize()

    /** Moves this vector toward [o] by factor [t] (0..1). */
    fun lerpTo(o: Vec3, t: Float) {
        x += (o.x - x) * t
        y += (o.y - y) * t
        z += (o.z - z) * t
    }

    fun clampedLength(maxLen: Float): Vec3 {
        val l = length()
        if (l > maxLen && l > 1e-6f) scale(maxLen / l)
        return this
    }

    override fun toString(): String = "Vec3($x, $y, $z)"
}
