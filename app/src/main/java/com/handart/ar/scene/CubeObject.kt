package com.handart.ar.scene

import com.handart.ar.core.AppConfig
import com.handart.ar.core.Quat
import com.handart.ar.core.Vec3

/** A single AR cube: transform, rigid-body state and animation timers. */
class CubeObject(
    val id: Int,
    val pos: Vec3,
    var color: Vec3,
    var colorIndex: Int
) {
    val vel: Vec3 = Vec3()
    val angVel: Vec3 = Vec3()
    var quat: Quat = Quat.identity()

    /** Base edge length before user scaling. */
    var size: Float = AppConfig.DEFAULT_CUBE_EDGE

    /** User scale (two-hand pinch or properties panel), 1.0 = default size. */
    var scale: Float = 1f

    /** 0..1 spawn animation progress. Physics is frozen until it reaches 1. */
    var spawnT: Float = 0f

    var dying: Boolean = false
    var dieT: Float = 0f

    /** Smoothed 0..1 selection glow. */
    var selectedAmount: Float = 0f

    /** Short-lived emissive flash (spawn, grab, release, delete). */
    var flash: Float = 0f

    /** True while a hand (or two) is holding this cube. */
    var grabbed: Boolean = false

    var lastTouchTime: Float = -10f

    /** Half of the current visual edge length. */
    val half: Float get() = size * scale * 0.5f

    /** Bounding sphere radius used by the simple physics. */
    val radius: Float get() = size * scale * 0.58f

    val alive: Boolean get() = !dying || dieT < AppConfig.DIE_DURATION

    fun spawnEase(): Float {
        // easeOutBack with a small overshoot
        val c1 = 1.70158f
        val c3 = c1 + 1f
        val x = spawnT - 1f
        return 1f + c3 * x * x * x + c1 * x * x
    }

    fun dieEase(): Float {
        val t = (dieT / AppConfig.DIE_DURATION).coerceIn(0f, 1f)
        val inv = 1f - t
        return inv * inv
    }

    /** Combined scale applied to the unit mesh for rendering. */
    fun visualScale(): Float = size * scale * spawnEase() * dieEase()

    fun startDeath() {
        if (dying) return
        dying = true
        dieT = 0f
        grabbed = false
    }
}
