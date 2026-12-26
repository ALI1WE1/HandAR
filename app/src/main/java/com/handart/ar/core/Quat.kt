package com.handart.ar.core

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Unit quaternion used for cube rotation. */
class Quat(var x: Float, var y: Float, var z: Float, var w: Float) {

    fun set(o: Quat) {
        x = o.x; y = o.y; z = o.z; w = o.w
    }

    fun set(x: Float, y: Float, z: Float, w: Float) {
        this.x = x; this.y = y; this.z = z; this.w = w
    }

    fun copy(): Quat = Quat(x, y, z, w)

    fun normalize(): Quat {
        val l = sqrt(x * x + y * y + z * z + w * w)
        if (l > 1e-8f) {
            x /= l; y /= l; z /= l; w /= l
        } else {
            x = 0f; y = 0f; z = 0f; w = 1f
        }
        return this
    }

    fun conjugate(): Quat = Quat(-x, -y, -z, w)

    operator fun times(o: Quat): Quat = Quat(
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w,
        w * o.w - x * o.x - y * o.y - z * o.z
    )

    /** Rotates [v] by this quaternion (v' = q * v * q^-1). */
    fun rotate(v: Vec3): Vec3 {
        val tx = 2f * (y * v.z - z * v.y)
        val ty = 2f * (z * v.x - x * v.z)
        val tz = 2f * (x * v.y - y * v.x)
        return Vec3(
            v.x + w * tx + (y * tz - z * ty),
            v.y + w * ty + (z * tx - x * tz),
            v.z + w * tz + (x * ty - y * tx)
        )
    }

    /** Writes the rotation as a column-major 4x4 matrix (translation is left untouched). */
    fun toMatrix(out: FloatArray, offset: Int = 0) {
        val xx = x * x; val yy = y * y; val zz = z * z
        val xy = x * y; val xz = x * z; val yz = y * z
        val wx = w * x; val wy = w * y; val wz = w * z
        out[offset + 0] = 1f - 2f * (yy + zz)
        out[offset + 1] = 2f * (xy + wz)
        out[offset + 2] = 2f * (xz - wy)
        out[offset + 4] = 2f * (xy - wz)
        out[offset + 5] = 1f - 2f * (xx + zz)
        out[offset + 6] = 2f * (yz + wx)
        out[offset + 8] = 2f * (xz + wy)
        out[offset + 9] = 2f * (yz - wx)
        out[offset + 10] = 1f - 2f * (xx + yy)
    }

    /** Writes the rotation as a column-major 3x3 matrix. */
    fun toMatrix3(out: FloatArray) {
        val xx = x * x; val yy = y * y; val zz = z * z
        val xy = x * y; val xz = x * z; val yz = y * z
        val wx = w * x; val wy = w * y; val wz = w * z
        out[0] = 1f - 2f * (yy + zz)
        out[1] = 2f * (xy + wz)
        out[2] = 2f * (xz - wy)
        out[3] = 2f * (xy - wz)
        out[4] = 1f - 2f * (xx + zz)
        out[5] = 2f * (yz + wx)
        out[6] = 2f * (xz + wy)
        out[7] = 2f * (yz - wx)
        out[8] = 1f - 2f * (xx + yy)
    }

    /** Smallest rotation angle (radians) between two orientations. */
    fun angleTo(o: Quat): Float {
        val d = abs(x * o.x + y * o.y + z * o.z + w * o.w).coerceIn(0f, 1f)
        return 2f * acos(d)
    }

    companion object {
        fun identity(): Quat = Quat(0f, 0f, 0f, 1f)

        fun fromAxisAngle(ax: Float, ay: Float, az: Float, angleRad: Float): Quat {
            val h = angleRad * 0.5f
            val s = sin(h)
            return Quat(ax * s, ay * s, az * s, cos(h))
        }

        /** Converts a column-major 3x3 rotation matrix into a quaternion. */
        fun fromRotationMatrix(m: FloatArray, offset: Int = 0): Quat {
            val m00 = m[offset + 0]; val m10 = m[offset + 1]; val m20 = m[offset + 2]
            val m01 = m[offset + 3]; val m11 = m[offset + 4]; val m21 = m[offset + 5]
            val m02 = m[offset + 6]; val m12 = m[offset + 7]; val m22 = m[offset + 8]
            val trace = m00 + m11 + m22
            var qx: Float; var qy: Float; var qz: Float; var qw: Float
            if (trace > 0f) {
                val s = sqrt(trace + 1f) * 2f
                qw = 0.25f * s
                qx = (m21 - m12) / s
                qy = (m02 - m20) / s
                qz = (m10 - m01) / s
            } else if (m00 > m11 && m00 > m22) {
                val s = sqrt(1f + m00 - m11 - m22) * 2f
                qw = (m21 - m12) / s
                qx = 0.25f * s
                qy = (m01 + m10) / s
                qz = (m02 + m20) / s
            } else if (m11 > m22) {
                val s = sqrt(1f + m11 - m00 - m22) * 2f
                qw = (m02 - m20) / s
                qx = (m01 + m10) / s
                qy = 0.25f * s
                qz = (m12 + m21) / s
            } else {
                val s = sqrt(1f + m22 - m00 - m11) * 2f
                qw = (m10 - m01) / s
                qx = (m02 + m20) / s
                qy = (m12 + m21) / s
                qz = 0.25f * s
            }
            return Quat(qx, qy, qz, qw).normalize()
        }

        /** Builds a rotation whose columns are the given orthonormal, right-handed axes. */
        fun fromBasis(xAxis: Vec3, yAxis: Vec3, zAxis: Vec3): Quat {
            val m = floatArrayOf(
                xAxis.x, xAxis.y, xAxis.z,
                yAxis.x, yAxis.y, yAxis.z,
                zAxis.x, zAxis.y, zAxis.z
            )
            return fromRotationMatrix(m)
        }

        /** Spherical interpolation; safe when [out] aliases [a] or [b]. */
        fun slerp(a: Quat, b: Quat, t: Float, out: Quat) {
            val ax = a.x; val ay = a.y; val az = a.z; val aw = a.w
            var bx = b.x; var by = b.y; var bz = b.z; var bw = b.w
            var dot = ax * bx + ay * by + az * bz + aw * bw
            if (dot < 0f) {
                dot = -dot
                bx = -bx; by = -by; bz = -bz; bw = -bw
            }
            if (dot > 0.9995f) {
                out.x = ax + (bx - ax) * t
                out.y = ay + (by - ay) * t
                out.z = az + (bz - az) * t
                out.w = aw + (bw - aw) * t
                out.normalize()
                return
            }
            val theta = acos(dot.coerceIn(-1f, 1f))
            val sinTheta = sin(theta)
            val w1 = sin((1f - t) * theta) / sinTheta
            val w2 = sin(t * theta) / sinTheta
            out.x = ax * w1 + bx * w2
            out.y = ay * w1 + by * w2
            out.z = az * w1 + bz * w2
            out.w = aw * w1 + bw * w2
            out.normalize()
        }
    }
}
