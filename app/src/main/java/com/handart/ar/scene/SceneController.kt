package com.handart.ar.scene

import android.graphics.Color
import com.handart.ar.core.AppConfig
import com.handart.ar.core.Quat
import com.handart.ar.core.Vec3
import com.handart.ar.core.WorldCamera
import com.handart.ar.tracking.HandFrame
import com.handart.ar.tracking.HandLandmark
import com.handart.ar.tracking.HandObservation
import com.handart.ar.ui.HudCursor
import com.handart.ar.ui.HudSnapshot
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

/**
 * The "brain" of HandAR. Runs on the GL thread once per frame and owns:
 *
 *  - per-hand derived data (pinch ratio, fist/open detection, depth, 3D orientation),
 *  - the gesture state machine (create, grab, rotate, two-hand scale, push/pull, fist delete),
 *  - cube animation and the rigid-body step (in the C++ core on a device),
 *  - the immutable HUD snapshot consumed by the overlay view.
 *
 * Everything lives in **world space**: the camera is an ARCore-tracked pose ([camera]) and
 * cubes keep fixed world coordinates, so they stay where they were placed when the phone
 * moves. Hand rays are cast from the camera through the fingertip; grabbing intersects that
 * ray with a plane through the cube and facing the camera.
 *
 * Gesture summary
 * ---------------
 *  Pinch (thumb+index) on empty space, then open  -> place a cube there (on the real surface
 *                                                     under the pointer when ARCore hit-tests one)
 *  Pinch on a cube and move                        -> carry it in world space on the camera plane
 *  Rotate the hand while pinching                  -> rotate the cube about the view axis
 *  Push / pull the pinching hand toward / away     -> cube moves further / closer along the ray
 *  Pinch the cube with BOTH hands and spread them  -> scale (and move) the cube
 *  Fist for 1 second with a cube selected          -> delete it
 *  Both hands open and spread for 1.2 s            -> toggle the glass UI
 */
class SceneController(private val camera: WorldCamera) {

    data class CubeInfo(val id: Int, val scale: Float, val colorRgb: Int, val colorIndex: Int)

    /** Surface hit provided by ARCore: world point and the surface normal at that point. */
    class HitInfo(val point: Vec3, val normal: Vec3)

    val cubes = ArrayList<CubeObject>()

    var selected: CubeObject? = null
        private set

    /** Real-world hit test for the current frame, installed by the AR renderer. */
    var hitTest: ((u: Float, v: Float) -> HitInfo?)? = null

    /** Latest HUD state (replaced once per frame, read by the UI thread). */
    @Volatile
    var hud: HudSnapshot = HudSnapshot()

    var onSelectionChanged: ((CubeInfo?) -> Unit)? = null
    var onHudToggleRequested: (() -> Unit)? = null

    var timeSec: Float = 0f
        private set

    private var nextId = 1
    private var colorCursor = 0

    private val hands = arrayOf(HandRuntime(0), HandRuntime(1))

    // interaction state
    private var grab: GrabState? = null
    private var two: TwoState? = null
    private var bothOpenTime = 0f
    private var hudToggleLocked = false
    private var pendingCenterSpawn = false

    /** Rigid-body step; runs in the C++ core on a device. */
    private val physics = PhysicsSolver.forAr()

    // scratch (never leaked outside)
    private val tmpScreen = FloatArray(3)
    private val tmpWorld = Vec3()
    private val tmpPlane = Vec3()
    private val tmpA = Vec3()
    private val tmpB = Vec3()
    private val tmpVel = Vec3()
    private val tmpQuat = Quat.identity()

    // ===================================================================== API

    /** Queues a cube at the screen centre; placed on the next frame when a surface is known. */
    fun createCubeCenter() {
        pendingCenterSpawn = true
    }

    fun deleteSelected() {
        selected?.let { deleteCube(it) }
    }

    fun resetScene() {
        for (c in cubes) c.startDeath()
        grab = null
        two = null
        for (h in hands) {
            h.createArmed = false
            h.grabbing = false
            h.suppressCreate = true
        }
        setSelected(null)
    }

    fun selectedInfoNow(): CubeInfo? = selected?.let { infoOf(it) }

    fun setSelectedScale(scale: Float) {
        val c = selected ?: return
        c.scale = scale.coerceIn(AppConfig.MIN_CUBE_SCALE, AppConfig.MAX_CUBE_SCALE)
        c.flash = max(c.flash, 0.3f)
        onSelectionChanged?.invoke(infoOf(c))
    }

    fun setSelectedColorIndex(index: Int) {
        val c = selected ?: return
        val i = index.coerceIn(0, AppConfig.PALETTE.size - 1)
        val p = AppConfig.PALETTE[i]
        c.color = Vec3(p[0], p[1], p[2])
        c.colorIndex = i
        c.flash = max(c.flash, 0.35f)
        onSelectionChanged?.invoke(infoOf(c))
    }

    // ================================================================ main loop

    fun update(dt: Float, frame: HandFrame?) {
        timeSec += dt
        val now = timeSec

        // 0. requests queued from the UI thread
        if (pendingCenterSpawn) {
            pendingCenterSpawn = false
            spawnCubeAtScreen(0.5f, 0.5f)
        }

        // 1. ingest tracking results
        if (frame != null) {
            for (obs in frame.hands) {
                hands[obs.slot and 1].ingest(obs, frame.imageAspect, dt, now)
            }
        }
        for (h in hands) {
            if (h.present && now - h.lastSeenTime > 0.45f) h.markMissing()
        }

        // 2-4. gestures only make sense while the AR camera is tracking
        if (camera.tracking) {
            handleInteraction(dt, now)
            updateHover()
            updateFistDelete()
            updateHudPose(dt)
        } else {
            cancelInteraction()
        }

        // 5. animation + physics
        updateCubes(dt)
        physics.step(cubes, heldCube(), dt)
    }

    private fun cancelInteraction() {
        grab?.let {
            it.hand.grabbing = false
            releaseCube(it.cube, it.vel, it.angVel)
            grab = null
        }
        two?.let {
            it.a.grabbing = false
            it.b.grabbing = false
            releaseCube(it.cube, it.vel, it.angVel)
            two = null
        }
        bothOpenTime = 0f
        hudToggleLocked = false
        for (h in hands) {
            h.createArmed = false
            h.suppressCreate = false
        }
    }

    private fun updateHover() {
        if (heldCube() != null) return
        var best: CubeObject? = null
        var bestScore = Float.MAX_VALUE
        for (h in hands) {
            if (!h.present) continue
            for (c in cubes) {
                if (!c.alive || c.dying || c.spawnT < 0.6f) continue
                val dist = screenDistanceToCube(h.pinchU, h.pinchV, c)
                val threshold = pickThreshold(c)
                if (dist < threshold) {
                    val score = dist - threshold * 0.35f
                    if (score < bestScore) {
                        bestScore = score
                        best = c
                    }
                }
            }
        }
        if (best != null) {
            setSelected(best)
        } else {
            val current = selected
            // Keep the glow on a freshly spawned cube while it is still scaling in.
            if (current == null || !current.alive || current.dying || current.spawnT >= 0.6f) {
                setSelected(null)
            }
        }
    }

    // =============================================================== interaction

    private fun handleInteraction(dt: Float, now: Float) {
        val h0 = hands[0]
        val h1 = hands[1]
        val pinch0 = h0.present && h0.pinching
        val pinch1 = h1.present && h1.pinching

        // ---------------- two-hand mode
        val t = two
        if (t != null) {
            if (!pinch0 || !pinch1) {
                val remaining: HandRuntime? = if (pinch0) h0 else if (pinch1) h1 else null
                val cube = t.cube
                if (remaining != null && cube.alive && !cube.dying) {
                    startGrab(remaining, cube, now)
                } else {
                    releaseCube(cube, t.vel, t.angVel)
                    h0.grabbing = false
                    h1.grabbing = false
                }
                two = null
                return
            }
            updateTwo(t, dt, now)
            return
        }

        // ---------------- one-hand grab mode
        val g = grab
        if (g != null) {
            val h = g.hand
            if (!h.present || !h.pinching || !g.cube.alive || g.cube.dying) {
                releaseCube(g.cube, g.vel, g.angVel)
                h.grabbing = false
                grab = null
                return
            }
            val other = if (h === h0) h1 else h0
            if (other.present && other.pinching &&
                screenDistanceToCube(other.pinchU, other.pinchV, g.cube) < pickThreshold(g.cube) * 1.5f
            ) {
                startTwo(g.cube, h, other)
                grab = null
                return
            }
            updateGrab(g, dt, now)
            return
        }

        // ---------------- idle: pinch start grabs a cube or arms creation
        if (pinch0 || pinch1) {
            var target: CubeObject? = null
            var bestScore = Float.MAX_VALUE
            for (h in hands) {
                if (!h.present || !h.pinching) continue
                for (c in cubes) {
                    if (!c.alive || c.dying || c.spawnT < 0.6f) continue
                    val dist = screenDistanceToCube(h.pinchU, h.pinchV, c)
                    val threshold = pickThreshold(c)
                    if (dist < threshold) {
                        val score = dist - threshold * 0.35f
                        if (score < bestScore) {
                            bestScore = score
                            target = c
                        }
                    }
                }
            }
            if (target != null) {
                if (pinch0 && pinch1) {
                    startTwo(target, h0, h1)
                } else {
                    val h = if (pinch0) h0 else h1
                    startGrab(h, target, now)
                }
                h0.createArmed = false
                h1.createArmed = false
            } else {
                if (pinch0 && !h0.suppressCreate) h0.createArmed = true
                if (pinch1 && !h1.suppressCreate) h1.createArmed = true
            }
        }

        // ---------------- cube creation happens when an armed pinch opens
        val release0 = h0.createArmed && (!h0.present || !h0.pinching)
        val release1 = h1.createArmed && (!h1.present || !h1.pinching)
        if (release0 || release1) {
            if (release0 && release1) {
                h0.createArmed = false
                h1.createArmed = false
                if (h0.present || h1.present) {
                    spawnCubeAtScreen((h0.pinchU + h1.pinchU) * 0.5f, (h0.pinchV + h1.pinchV) * 0.5f)
                }
            } else if (release0) {
                h0.createArmed = false
                if (h0.present) spawnCubeAtScreen(h0.pinchU, h0.pinchV)
            } else {
                h1.createArmed = false
                if (h1.present) spawnCubeAtScreen(h1.pinchU, h1.pinchV)
            }
        }
        if (!pinch0) h0.suppressCreate = false
        if (!pinch1) h1.suppressCreate = false
    }

    private fun startGrab(h: HandRuntime, cube: CubeObject, now: Float) {
        val dist = camera.forwardDistance(cube.pos).coerceAtLeast(AppConfig.AR_MIN_DIST)
        if (!camera.rayPlaneHit(h.pinchU, h.pinchV, cube.pos, camera.forward, tmpWorld)) {
            tmpWorld.set(cube.pos)
        }
        val offset = Vec3(cube.pos.x - tmpWorld.x, cube.pos.y - tmpWorld.y, cube.pos.z - tmpWorld.z)
        val g = GrabState(h, cube, dist, offset, h.depth, cube.quat.copy(), h.orient.copy(), cube.pos.copy())
        g.prevTarget.set(cube.pos)
        grab = g
        setSelected(cube)
        cube.grabbed = true
        cube.flash = max(cube.flash, 0.35f)
        cube.lastTouchTime = now
        h.grabbing = true
        h.createArmed = false
    }

    private fun updateGrab(g: GrabState, dt: Float, now: Float) {
        val h = g.hand
        val cube = g.cube

        // Target: ray through the pinch point on the camera-facing plane at `dist`, shifted
        // by the accumulated hand-depth change (push forward -> further away, pull -> closer).
        // Hand moves toward the camera (depth shrinks) -> cube is pushed further away.
        val depthDelta = (h.depth - g.startHandDepth) * AppConfig.DEPTH_PUSH_GAIN
        val dist = (g.planeDist - depthDelta).coerceIn(AppConfig.AR_MIN_DIST, AppConfig.AR_MAX_DIST)
        camera.rayPoint(0.5f, 0.5f, dist, tmpPlane)
        if (camera.rayPlaneHit(h.pinchU, h.pinchV, tmpPlane, camera.forward, tmpWorld)) {
            val tx = tmpWorld.x + g.offset.x
            val ty = tmpWorld.y + g.offset.y
            val tz = tmpWorld.z + g.offset.z
            if (dt > 1e-4f) {
                val k = min(1f, dt * 14f)
                g.vel.x += ((tx - g.prevTarget.x) / dt - g.vel.x) * k
                g.vel.y += ((ty - g.prevTarget.y) / dt - g.vel.y) * k
                g.vel.z += ((tz - g.prevTarget.z) / dt - g.vel.z) * k
                g.vel.clampedLength(AppConfig.MAX_RELEASE_SPEED)
            }
            g.prevTarget.set(tx, ty, tz)
            g.target.set(tx, ty, tz)
        }

        val follow = 1f - exp(-dt * 26f)
        cube.pos.x += (g.target.x - cube.pos.x) * follow
        cube.pos.y += (g.target.y - cube.pos.y) * follow
        cube.pos.z += (g.target.z - cube.pos.z) * follow

        // Rotation: the hand's 3D orientation delta (relative to grab start) is applied
        // to the cube's orientation at grab time, about the current view axis.
        handRelativeRotation(h.orient, g.startHandQuat, tmpQuat)
        val camQ = camera.orientation
        tmpQuat.set(camQ * tmpQuat * camQ.conjugate())
        if (tmpQuat.angleTo(g.prevRel) < 1.2f) {
            val targetQ = tmpQuat * g.startCubeQuat
            Quat.slerp(cube.quat, targetQ, 1f - exp(-dt * 20f), cube.quat)
        }
        estimateAngularVelocity(tmpQuat, g.prevRel, dt, g.angVel)
        g.prevRel.set(tmpQuat)

        cube.grabbed = true
        cube.lastTouchTime = now
        cube.vel.set(g.vel)
        h.grabbing = true
    }

    private fun releaseCube(cube: CubeObject, vel: Vec3, angVel: Vec3) {
        cube.grabbed = false
        if (!cube.alive || cube.dying) return
        tmpVel.set(
            vel.x * AppConfig.RELEASE_VELOCITY_GAIN,
            vel.y * AppConfig.RELEASE_VELOCITY_GAIN,
            vel.z * AppConfig.RELEASE_VELOCITY_GAIN
        )
        tmpVel.clampedLength(AppConfig.MAX_RELEASE_SPEED)
        cube.vel.set(tmpVel)
        cube.angVel.set(angVel).clampedLength(AppConfig.MAX_ANGULAR_SPEED)
        cube.lastTouchTime = timeSec
        cube.flash = max(cube.flash, 0.3f)
    }

    private fun startTwo(cube: CubeObject, a: HandRuntime, b: HandRuntime) {
        val dist = camera.forwardDistance(cube.pos).coerceAtLeast(AppConfig.AR_MIN_DIST)
        camera.rayPoint(0.5f, 0.5f, dist, tmpPlane)
        if (!camera.rayPlaneHit(a.pinchU, a.pinchV, tmpPlane, camera.forward, tmpA)) tmpA.set(cube.pos)
        if (!camera.rayPlaneHit(b.pinchU, b.pinchV, tmpPlane, camera.forward, tmpB)) tmpB.set(cube.pos)
        val d = max(0.02f, (tmpB - tmpA).length())
        val midX = (tmpA.x + tmpB.x) * 0.5f
        val midY = (tmpA.y + tmpB.y) * 0.5f
        val midZ = (tmpA.z + tmpB.z) * 0.5f
        val offset = Vec3(cube.pos.x - midX, cube.pos.y - midY, cube.pos.z - midZ)
        val t = TwoState(
            cube, a, b, dist, d, cube.scale,
            cube.quat.copy(), a.orient.copy(), offset,
            Vec3(midX, midY, midZ)
        )
        t.prevRel.set(Quat.identity())
        two = t
        setSelected(cube)
        cube.grabbed = true
        cube.flash = max(cube.flash, 0.35f)
        a.grabbing = true
        b.grabbing = true
        a.createArmed = false
        b.createArmed = false
    }

    private fun updateTwo(t: TwoState, dt: Float, now: Float) {
        val cube = t.cube
        camera.rayPoint(0.5f, 0.5f, t.planeDist, tmpPlane)
        if (!camera.rayPlaneHit(t.a.pinchU, t.a.pinchV, tmpPlane, camera.forward, tmpA)) tmpA.set(t.lastTarget)
        if (!camera.rayPlaneHit(t.b.pinchU, t.b.pinchV, tmpPlane, camera.forward, tmpB)) tmpB.set(t.lastTarget)
        val d = max(0.02f, (tmpB - tmpA).length())
        val midX = (tmpA.x + tmpB.x) * 0.5f
        val midY = (tmpA.y + tmpB.y) * 0.5f
        val midZ = (tmpA.z + tmpB.z) * 0.5f

        val ratio = (d / t.startDist).coerceIn(0.1f, 6f)
        cube.scale = (t.startScale * ratio).coerceIn(AppConfig.MIN_CUBE_SCALE, AppConfig.MAX_CUBE_SCALE)

        val tx = midX + t.offset.x
        val ty = midY + t.offset.y
        val tz = midZ + t.offset.z

        if (dt > 1e-4f) {
            val k = min(1f, dt * 14f)
            t.vel.x += ((tx - t.lastTarget.x) / dt - t.vel.x) * k
            t.vel.y += ((ty - t.lastTarget.y) / dt - t.vel.y) * k
            t.vel.z += ((tz - t.lastTarget.z) / dt - t.vel.z) * k
            t.vel.clampedLength(AppConfig.MAX_RELEASE_SPEED)
        }
        t.lastTarget.set(tx, ty, tz)

        val follow = 1f - exp(-dt * 26f)
        cube.pos.x += (tx - cube.pos.x) * follow
        cube.pos.y += (ty - cube.pos.y) * follow
        cube.pos.z += (tz - cube.pos.z) * follow

        handRelativeRotation(t.a.orient, t.startHandQuat, tmpQuat)
        val camQ = camera.orientation
        tmpQuat.set(camQ * tmpQuat * camQ.conjugate())
        if (tmpQuat.angleTo(t.prevRel) < 1.2f) {
            val targetQ = tmpQuat * t.startCubeQuat
            Quat.slerp(cube.quat, targetQ, 1f - exp(-dt * 20f), cube.quat)
        }
        estimateAngularVelocity(tmpQuat, t.prevRel, dt, t.angVel)
        t.prevRel.set(tmpQuat)

        cube.grabbed = true
        cube.lastTouchTime = now
        cube.vel.set(t.vel)
        t.a.grabbing = true
        t.b.grabbing = true
    }

    /**
     * Rotation of the hand since the grab started, converted from the image frame
     * (x right, y DOWN) used by MediaPipe landmarks into a camera frame (x right, y UP).
     * A reflection F = diag(1,-1,1) maps camera -> image, so a relative rotation
     * q = (x,y,z,w) becomes (-x, y, -z, w) in the camera frame.
     */
    private fun handRelativeRotation(current: Quat, start: Quat, out: Quat) {
        val q = current * start.conjugate()
        out.set(-q.x, q.y, -q.z, q.w)
    }

    private fun estimateAngularVelocity(qRel: Quat, prevRel: Quat, dt: Float, out: Vec3) {
        if (dt <= 1e-4f) return
        val dq = qRel * prevRel.conjugate()
        val w = dq.w
        val angle = 2f * acos(abs(w).coerceIn(0f, 1f))
        if (angle < 1e-3f || angle > 1.3f) return
        val sinHalf = sqrt(max(1e-8f, 1f - w * w))
        val sign = if (w < 0f) -1f else 1f
        val k = angle / (dt * sinHalf) * sign
        val blend = min(1f, dt * 12f)
        out.x += (dq.x * k - out.x) * blend
        out.y += (dq.y * k - out.y) * blend
        out.z += (dq.z * k - out.z) * blend
        out.clampedLength(AppConfig.MAX_ANGULAR_SPEED)
    }

    private fun updateFistDelete() {
        if (heldCube() != null) return
        val sel = selected ?: return
        if (sel.dying) return
        for (h in hands) {
            if (!h.present || !h.isFist) continue
            if (h.fistTime >= AppConfig.FIST_HOLD_SECONDS && !h.fistConsumed) {
                h.fistConsumed = true
                deleteCube(sel)
                return
            }
        }
    }

    private fun updateHudPose(dt: Float) {
        val a = hands[0]
        val b = hands[1]
        // Screen-normalized distance between the two hands (u spans the screen width).
        val spread = max(abs(a.pinchU - b.pinchU), abs(a.pinchV - b.pinchV))
        val pose = heldCube() == null && a.present && b.present &&
            a.isOpen && b.isOpen && spread > AppConfig.HUD_POSE_MIN_SPREAD
        if (pose) {
            bothOpenTime += dt
            if (bothOpenTime >= AppConfig.HUD_TOGGLE_HOLD_SECONDS && !hudToggleLocked) {
                hudToggleLocked = true
                onHudToggleRequested?.invoke()
            }
        } else {
            bothOpenTime = 0f
            hudToggleLocked = false
        }
    }

    // ==================================================================== scene

    private fun heldCube(): CubeObject? = grab?.cube ?: two?.cube

    private fun setSelected(c: CubeObject?) {
        if (selected === c) return
        selected = c
        onSelectionChanged?.invoke(if (c == null) null else infoOf(c))
    }

    private fun infoOf(c: CubeObject): CubeInfo = CubeInfo(c.id, c.scale, colorToArgb(c.color), c.colorIndex)

    private fun colorToArgb(c: Vec3?): Int {
        if (c == null) return 0
        return Color.rgb(
            (c.x * 255f).toInt().coerceIn(0, 255),
            (c.y * 255f).toInt().coerceIn(0, 255),
            (c.z * 255f).toInt().coerceIn(0, 255)
        )
    }

    private fun deleteCube(c: CubeObject) {
        if (c.dying) return
        c.startDeath()
        c.flash = 1f
        val g = grab
        if (g != null && g.cube === c) {
            g.hand.grabbing = false
            g.hand.suppressCreate = true
            grab = null
        }
        val t = two
        if (t != null && t.cube === c) {
            t.a.grabbing = false
            t.b.grabbing = false
            t.a.suppressCreate = true
            t.b.suppressCreate = true
            two = null
        }
        if (selected === c) setSelected(null)
    }

    private fun pickThreshold(c: CubeObject): Float {
        if (!camera.project(c.pos, tmpScreen)) return 0f
        return camera.normalizedRadius(c.half, tmpScreen[2]) * 1.35f + AppConfig.PICK_EXTRA_MARGIN
    }

    /** Height-normalized screen distance between a pointer (u,v) and the cube's projected centre. */
    private fun screenDistanceToCube(su: Float, sv: Float, c: CubeObject): Float {
        if (!camera.project(c.pos, tmpScreen)) return Float.MAX_VALUE
        val dx = (su - tmpScreen[0]) * camera.screenAspect
        val dy = sv - tmpScreen[1]
        return sqrt(dx * dx + dy * dy)
    }

    /**
     * Spawns a cube under the screen point (su, sv). When ARCore reports a real surface under
     * that point the cube is placed on it (offset by half its edge along the surface normal),
     * otherwise it appears [depth] meters in front of the camera along the pointer ray.
     */
    fun spawnCubeAtScreen(su: Float, sv: Float, depth: Float = AppConfig.SPAWN_DEPTH): CubeObject? {
        val held = heldCube()
        if (cubes.size >= AppConfig.MAX_CUBES) {
            val oldest = cubes.filter { !it.dying && it !== held }.minByOrNull { it.id } ?: return null
            cubes.remove(oldest)
            if (selected === oldest) setSelected(null)
        }
        val u = su.coerceIn(0.04f, 0.96f)
        val v = sv.coerceIn(0.06f, 0.94f)
        val half = AppConfig.DEFAULT_CUBE_EDGE * 0.5f
        val hit = hitTest?.invoke(u, v)
        if (hit != null) {
            val lift = half + 0.004f
            tmpWorld.set(
                hit.point.x + hit.normal.x * lift,
                hit.point.y + hit.normal.y * lift,
                hit.point.z + hit.normal.z * lift
            )
        } else {
            camera.rayPoint(u, v, depth, tmpWorld)
        }
        val idx = colorCursor % AppConfig.PALETTE.size
        val p = AppConfig.PALETTE[idx]
        colorCursor++
        val cube = CubeObject(
            nextId++,
            Vec3(tmpWorld.x, tmpWorld.y, tmpWorld.z),
            Vec3(p[0], p[1], p[2]),
            idx
        )
        cube.flash = 1f
        cubes.add(cube)
        setSelected(cube)
        return cube
    }

    private fun updateCubes(dt: Float) {
        val held = heldCube()
        for (i in cubes.indices) {
            val c = cubes[i]
            if (c.spawnT < 1f) {
                c.spawnT = min(1f, c.spawnT + dt / AppConfig.SPAWN_DURATION)
                c.flash = max(c.flash, (1f - c.spawnT) * 1.3f)
                val s = 1f - c.spawnT
                c.quat.set(Quat.fromAxisAngle(0f, 1f, 0f, s * s * 2.8f))
                if (c.spawnT >= 1f) {
                    c.quat.set(Quat.identity())
                    c.vel.set(0f, 0f, 0f)
                    c.angVel.set(rand(-0.5f, 0.5f), rand(-0.5f, 0.5f), rand(-0.5f, 0.5f))
                }
            }
            if (c.dying) c.dieT += dt
            c.flash = max(0f, c.flash - dt * 1.9f)
            c.grabbed = (c === held)
            val targetSel = if (c === selected && !c.dying) 1f else 0f
            c.selectedAmount += (targetSel - c.selectedAmount) * min(1f, dt * 10f)
        }
        // remove finished cubes (stable compaction)
        var w = 0
        for (r in cubes.indices) {
            val c = cubes[r]
            if (c.dying && c.dieT >= AppConfig.DIE_DURATION) {
                if (selected === c) setSelected(null)
            } else {
                cubes[w++] = c
            }
        }
        while (cubes.size > w) cubes.removeAt(cubes.size - 1)
    }

    // ====================================================================== HUD

    /** Builds a fresh immutable HUD snapshot. Called by the renderer at ~30 Hz. */
    fun refreshHud(fps: Int) {
        val held = heldCube()
        val sel = selected
        val cursors = ArrayList<HudCursor>(2)
        var handCount = 0
        for (h in hands) {
            if (!h.present) continue
            handCount++
            val fistActive = h.isFist && sel != null && !sel.dying && held == null
            val progress = if (fistActive) (h.fistTime / AppConfig.FIST_HOLD_SECONDS).coerceIn(0f, 1f) else 0f
            cursors.add(
                HudCursor(
                    cursorU = h.cursorU,
                    cursorV = h.cursorV,
                    pinching = h.pinching,
                    pinchStrength = h.pinchStrength,
                    grabbing = h.grabbing,
                    grabColor = if (h.grabbing) colorToArgb(held?.color ?: sel?.color) else 0,
                    fistActive = fistActive,
                    fistProgress = progress,
                    open = h.isOpen
                )
            )
            h.grabbing = false
        }
        var alive = 0
        for (c in cubes) if (!c.dying) alive++
        hud = HudSnapshot(
            cursors = cursors,
            fps = fps,
            handCount = handCount,
            cubeCount = alive,
            selectedId = sel?.id ?: -1,
            selectedColor = colorToArgb(sel?.color)
        )
    }

    private fun rand(minV: Float, maxV: Float): Float = Random.nextFloat() * (maxV - minV) + minV

    // =============================================================== state types

    private class GrabState(
        val hand: HandRuntime,
        val cube: CubeObject,
        /** Distance of the camera-facing interaction plane, along the camera forward axis. */
        val planeDist: Float,
        /** World-space offset between the cube centre and the ray/plane hit at grab time. */
        val offset: Vec3,
        val startHandDepth: Float,
        val startCubeQuat: Quat,
        val startHandQuat: Quat,
        val target: Vec3
    ) {
        val prevTarget = Vec3()
        val vel = Vec3()
        val angVel = Vec3()
        val prevRel = Quat.identity()
    }

    private class TwoState(
        val cube: CubeObject,
        val a: HandRuntime,
        val b: HandRuntime,
        /** Distance of the camera-facing interaction plane, along the camera forward axis. */
        val planeDist: Float,
        val startDist: Float,
        val startScale: Float,
        val startCubeQuat: Quat,
        val startHandQuat: Quat,
        val offset: Vec3,
        val lastTarget: Vec3
    ) {
        val vel = Vec3()
        val angVel = Vec3()
        val prevRel = Quat.identity()
    }

    /**
     * Per-hand derived state.
     */
    private inner class HandRuntime(val slot: Int) {
        var present = false
        var lastSeenTime = -10f
        var label = ""
        val landmarks = FloatArray(HandLandmark.COUNT * 3)

        var handSize = 0.12f
        var depth = 0.45f
        private var depthInit = false

        var cursorU = 0.5f
        var cursorV = 0.5f
        var pinchU = 0.5f
        var pinchV = 0.5f
        var pinchRatio = 1f
        var pinchStrength = 0f
        var pinching = false
        private var pinchFrames = 0
        var createArmed = false
        var suppressCreate = false
        var isFist = false
        var isOpen = false
        var fistTime = 0f
        var fistConsumed = false
        var grabbing = false
        val orient = Quat.identity()

        private val f = Vec3()
        private val s = Vec3()
        private val s2 = Vec3()
        private val n = Vec3()
        private var hasOrient = false

        private fun lmX(i: Int) = landmarks[i * 3]
        private fun lmY(i: Int) = landmarks[i * 3 + 1]
        private fun lmZ(i: Int) = landmarks[i * 3 + 2]

        fun ingest(obs: HandObservation, ac: Float, dt: Float, now: Float) {
            val first = !present
            System.arraycopy(obs.landmarks, 0, landmarks, 0, landmarks.size)
            label = obs.handedness
            present = true
            lastSeenTime = now

            // hand span: wrist -> middle-finger MCP (isotropic, height-normalized)
            val sx = (lmX(HandLandmark.MIDDLE_MCP) - lmX(HandLandmark.WRIST)) * ac
            val sy = lmY(HandLandmark.MIDDLE_MCP) - lmY(HandLandmark.WRIST)
            val span = sqrt(sx * sx + sy * sy).coerceAtLeast(0.03f)
            handSize = if (first) span else handSize + (span - handSize) * min(1f, dt * 12f)
            val d = depthFromHandSpan(handSize)
            depth = if (first || !depthInit) {
                depthInit = true
                d
            } else {
                depth + (d - depth) * min(1f, dt * 6f)
            }

            // pinch ratio: 3D distance thumb-tip <-> index-tip, normalised by hand size
            val pdx = (lmX(HandLandmark.INDEX_TIP) - lmX(HandLandmark.THUMB_TIP)) * ac
            val pdy = lmY(HandLandmark.INDEX_TIP) - lmY(HandLandmark.THUMB_TIP)
            val pdz = (lmZ(HandLandmark.INDEX_TIP) - lmZ(HandLandmark.THUMB_TIP)) * ac
            val ratio = sqrt(pdx * pdx + pdy * pdy + pdz * pdz) / handSize
            pinchRatio = if (first) ratio else pinchRatio + (ratio - pinchRatio) * min(1f, dt * 24f)

            // finger extension
            val indexExt = fingerExtended(HandLandmark.INDEX_TIP, HandLandmark.INDEX_PIP, ac)
            val middleExt = fingerExtended(HandLandmark.MIDDLE_TIP, HandLandmark.MIDDLE_PIP, ac)
            val ringExt = fingerExtended(HandLandmark.RING_TIP, HandLandmark.RING_PIP, ac)
            val pinkyExt = fingerExtended(HandLandmark.PINKY_TIP, HandLandmark.PINKY_PIP, ac)
            isFist = !indexExt && !middleExt && !ringExt && !pinkyExt
            isOpen = indexExt && middleExt && ringExt && pinkyExt && pinchRatio > 0.9f

            // pinch state machine: hysteresis + 2-frame debounce
            val threshold = if (pinching) AppConfig.PINCH_OFF else AppConfig.PINCH_ON
            val want = !isFist && pinchRatio < threshold
            if (want != pinching) {
                pinchFrames++
                if (pinchFrames >= 2) {
                    pinching = want
                    pinchFrames = 0
                    if (pinching) createArmed = false
                }
            } else {
                pinchFrames = 0
            }
            pinchStrength = ((AppConfig.PINCH_OFF - pinchRatio) /
                (AppConfig.PINCH_OFF - AppConfig.PINCH_ON)).coerceIn(0f, 1f)

            // fist hold timer
            if (isFist) {
                fistTime += dt
            } else {
                fistTime = 0f
                fistConsumed = false
            }

            // smoothed screen positions of the index tip (cursor) and pinch midpoint
            val scr = obs.screen
            val k = if (first) 1f else min(1f, dt * 26f)
            if (scr != null) {
                val i = HandLandmark.INDEX_TIP
                val t = HandLandmark.THUMB_TIP
                cursorU += (scr[i * 2] - cursorU) * k
                cursorV += (scr[i * 2 + 1] - cursorV) * k
                pinchU += ((scr[i * 2] + scr[t * 2]) * 0.5f - pinchU) * k
                pinchV += ((scr[i * 2 + 1] + scr[t * 2 + 1]) * 0.5f - pinchV) * k
            } else {
                // synthetic frames without a screen mapping: landmarks are screen coords
                val i = HandLandmark.INDEX_TIP
                val t = HandLandmark.THUMB_TIP
                cursorU += (lmX(i) - cursorU) * k
                cursorV += (lmY(i) - cursorV) * k
                pinchU += ((lmX(i) + lmX(t)) * 0.5f - pinchU) * k
                pinchV += ((lmY(i) + lmY(t)) * 0.5f - pinchV) * k
            }

            // 3D hand orientation from landmarks (palm frame)
            f.set(
                (lmX(HandLandmark.MIDDLE_MCP) - lmX(HandLandmark.WRIST)) * ac,
                lmY(HandLandmark.MIDDLE_MCP) - lmY(HandLandmark.WRIST),
                (lmZ(HandLandmark.MIDDLE_MCP) - lmZ(HandLandmark.WRIST)) * ac
            )
            s.set(
                (lmX(HandLandmark.PINKY_MCP) - lmX(HandLandmark.INDEX_MCP)) * ac,
                lmY(HandLandmark.PINKY_MCP) - lmY(HandLandmark.INDEX_MCP),
                (lmZ(HandLandmark.PINKY_MCP) - lmZ(HandLandmark.INDEX_MCP)) * ac
            )
            if (f.lengthSq() > 1e-9f && s.lengthSq() > 1e-9f) {
                f.normalize()
                val proj = s.dot(f)
                s2.set(s.x - f.x * proj, s.y - f.y * proj, s.z - f.z * proj)
                if (s2.lengthSq() > 1e-9f) {
                    s2.normalize()
                    n.set(s2.cross(f)).normalize() // right-handed basis: X x Y = Z
                    val q = Quat.fromBasis(s2, f, n)
                    if (!hasOrient) {
                        orient.set(q)
                        hasOrient = true
                    } else if (orient.angleTo(q) < 1.0f) {
                        Quat.slerp(orient, q, min(1f, dt * 16f), orient)
                    }
                }
            }
        }

        fun markMissing() {
            if (!present) return
            present = false
            pinching = false
            pinchFrames = 0
            pinchStrength = 0f
            createArmed = false
            suppressCreate = false
            fistTime = 0f
            fistConsumed = false
            grabbing = false
            depthInit = false
            isFist = false
            isOpen = false
            hasOrient = false
        }

        private fun fingerExtended(tip: Int, pip: Int, ac: Float): Boolean {
            val wx = lmX(HandLandmark.WRIST)
            val wy = lmY(HandLandmark.WRIST)
            val tdx = (lmX(tip) - wx) * ac
            val tdy = lmY(tip) - wy
            val pdx = (lmX(pip) - wx) * ac
            val pdy = lmY(pip) - wy
            val tipLen = sqrt(tdx * tdx + tdy * tdy)
            val pipLen = sqrt(pdx * pdx + pdy * pdy)
            return tipLen > pipLen * 1.12f + 0.015f
        }
    }

    companion object {
        private val TAN_HALF_FOV = tan(Math.toRadians(AppConfig.FOV_Y_DEG.toDouble()) * 0.5).toFloat()

        /**
         * Estimates the hand distance from the apparent wrist->middle-MCP span
         * (height-normalized units), assuming the nominal hand size and field of view.
         */
        fun depthFromHandSpan(span: Float): Float {
            if (span < 1e-4f) return AppConfig.HAND_DEPTH_MAX
            val d = AppConfig.HAND_SPAN_METERS / (2f * span * TAN_HALF_FOV)
            return d.coerceIn(AppConfig.HAND_DEPTH_MIN, AppConfig.HAND_DEPTH_MAX)
        }
    }
}
