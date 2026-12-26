package com.handart.ar

import com.handart.ar.core.AppConfig
import com.handart.ar.core.ViewMapper
import com.handart.ar.scene.CubeObject
import com.handart.ar.scene.SceneController
import com.handart.ar.tracking.HandFrame
import com.handart.ar.tracking.HandObservation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/**
 * Drives [SceneController] with synthetic MediaPipe-style hand landmarks and verifies
 * every gesture end to end: create, grab/move/release, two-hand scale, push/pull depth,
 * rotation and fist-hold delete.
 *
 * Landmarks are generated in "hand units" (1.0 = wrist -> middle-finger MCP) and mapped
 * into normalized image coordinates exactly like a real detection would be.
 */
class SceneControllerTest {

    private val dt = 1f / 60f
    private val screenW = 1080
    private val screenH = 2400
    private val contentAspect = 0.75f // portrait 3:4 upright camera content

    private lateinit var mapper: ViewMapper
    private lateinit var scene: SceneController
    private var timeSec = 0f
    private var seq = 0L

    // ------------------------------------------------------------------ poses

    /** Open hand, palm to camera, fingers up. (x right, y down, isotropic hand units) */
    private val openPose = floatArrayOf(
        0f, 0f,                                  // 0 wrist
        -0.35f, -0.25f, -0.55f, -0.45f, -0.72f, -0.62f, -0.85f, -0.78f,   // thumb 1..4
        -0.28f, -0.95f, -0.32f, -1.35f, -0.34f, -1.58f, -0.36f, -1.80f,   // index 5..8
        0.00f, -1.00f, 0.00f, -1.45f, 0.00f, -1.70f, 0.00f, -1.95f,       // middle 9..12
        0.25f, -0.95f, 0.27f, -1.35f, 0.28f, -1.58f, 0.29f, -1.78f,       // ring 13..16
        0.48f, -0.85f, 0.52f, -1.15f, 0.54f, -1.32f, 0.56f, -1.48f        // pinky 17..20
    )

    /** Thumb tip and index tip touching (distance ~0.07 hand units). */
    private val pinchPose = openPose.copyOf().also {
        it[3 * 2] = -0.55f; it[3 * 2 + 1] = -1.25f
        it[4 * 2] = -0.42f; it[4 * 2 + 1] = -1.70f
        it[8 * 2] = -0.38f; it[8 * 2 + 1] = -1.76f
    }

    /** Closed fist: every finger tip is closer to the wrist than its PIP joint. */
    private val fistPose = openPose.copyOf().also {
        it[4 * 2] = 0.05f; it[4 * 2 + 1] = -0.35f
        it[6 * 2] = -0.30f; it[6 * 2 + 1] = -1.00f
        it[8 * 2] = -0.08f; it[8 * 2 + 1] = -0.55f
        it[10 * 2] = 0.00f; it[10 * 2 + 1] = -1.05f
        it[12 * 2] = 0.05f; it[12 * 2 + 1] = -0.52f
        it[14 * 2] = 0.25f; it[14 * 2 + 1] = -1.00f
        it[16 * 2] = 0.18f; it[16 * 2 + 1] = -0.52f
        it[18 * 2] = 0.48f; it[18 * 2 + 1] = -0.90f
        it[20 * 2] = 0.30f; it[20 * 2 + 1] = -0.55f
    }

    @Before
    fun setUp() {
        mapper = ViewMapper()
        mapper.update(screenW, screenH, contentAspect)
        scene = SceneController(mapper)
        timeSec = 0f
        seq = 0L
    }

    // ---------------------------------------------------------------- helpers

    /**
     * Builds a [HandObservation] for [pose] so that the midpoint between thumb tip and
     * index tip (the pointer used by the app) lands on image point ([imageU], [imageV]).
     *
     * @param span apparent wrist -> middle-MCP distance in height-normalized units
     *             (0.2 corresponds to a hand roughly 35 cm from the camera)
     * @param rotationRad in-plane hand rotation in image space (positive = clockwise on screen)
     */
    private fun handPose(
        pose: FloatArray,
        imageU: Float,
        imageV: Float,
        span: Float,
        rotationRad: Float = 0f,
        slot: Int = 0
    ): HandObservation {
        val refX = (pose[4 * 2] + pose[8 * 2]) * 0.5f
        val refY = (pose[4 * 2 + 1] + pose[8 * 2 + 1]) * 0.5f
        val c = cos(rotationRad)
        val s = sin(rotationRad)
        val arr = FloatArray(63)
        for (i in 0 until 21) {
            val hx = pose[i * 2] - refX
            val hy = pose[i * 2 + 1] - refY
            val rx = hx * c - hy * s
            val ry = hx * s + hy * c
            arr[i * 3] = imageU + rx * span / contentAspect
            arr[i * 3 + 1] = imageV + ry * span
            arr[i * 3 + 2] = 0f
        }
        return HandObservation(slot, arr, if (slot == 0) "Right" else "Left", 0.95f)
    }

    private fun step(hands: List<HandObservation>, frames: Int = 1) {
        repeat(frames) {
            timeSec += dt
            seq++
            scene.update(dt, HandFrame(hands, (timeSec * 1000f).toLong(), seq))
        }
    }

    /** Screen-space projection of a cube's centre. */
    private fun cubeScreen(c: CubeObject): FloatArray {
        val out = FloatArray(3)
        mapper.project(c.pos, out)
        return out
    }

    /** Inverse of the center-crop mapping: screen normalized -> upright image normalized. */
    private fun imageFromScreen(su: Float, sv: Float): FloatArray {
        val screenAspect = screenW.toFloat() / screenH
        val fx = minOf(1f, screenAspect / contentAspect)
        val fy = minOf(1f, contentAspect / screenAspect)
        return floatArrayOf(0.5f + (su - 0.5f) * fx, 0.5f + (sv - 0.5f) * fy)
    }

    /** Spawns a cube at the screen centre and lets it finish spawning and settle on the floor. */
    private fun spawnSettledCube(): CubeObject {
        val cube = scene.spawnCubeAtScreen(0.5f, 0.5f)!!
        step(emptyList(), 150)
        return cube
    }

    // ------------------------------------------------------------------ tests

    @Test
    fun pinchOnEmptySpaceThenOpen_spawnsCubeAtPointer() {
        val img = imageFromScreen(0.42f, 0.48f)
        step(listOf(handPose(openPose, img[0], img[1], 0.2f)), 6)
        assertTrue("open hand must not create anything", scene.cubes.isEmpty())

        step(listOf(handPose(pinchPose, img[0], img[1], 0.2f)), 10)
        assertTrue("pinching alone must not create a cube yet", scene.cubes.isEmpty())

        step(listOf(handPose(openPose, img[0], img[1], 0.2f)), 3)
        assertEquals("opening the pinch should spawn exactly one cube", 1, scene.cubes.size)

        val cube = scene.cubes[0]
        val out = FloatArray(3)
        mapper.project(cube.pos, out)
        assertEquals("cube should spawn under the pinch (x)", 0.42f, out[0], 0.05f)
        assertEquals("cube should spawn under the pinch (y)", 0.48f, out[1], 0.06f)
        assertEquals(AppConfig.SPAWN_DEPTH, -cube.pos.z, 0.02f)
        assertTrue("spawn animation should be running", cube.spawnT < 1f)
        assertSame("new cube becomes the selection", cube, scene.selected)
    }

    @Test
    fun grabMoveAndRelease_carriesCubeThenLeavesItWithPhysics() {
        val cube = spawnSettledCube()
        assertEquals("cube should rest on the floor", AppConfig.GROUND_Y + cube.half, cube.pos.y, 0.03f)

        val s = cubeScreen(cube)
        val img = imageFromScreen(s[0], s[1])
        step(listOf(handPose(openPose, img[0], img[1], 0.2f)), 8)
        assertSame("hovering over a cube selects it", cube, scene.selected)
        assertFalse("hovering must not grab", cube.grabbed)

        step(listOf(handPose(pinchPose, img[0], img[1], 0.2f)), 8)
        assertTrue("pinching on the cube should grab it", cube.grabbed)

        // drag the hand to the right and up on screen
        val target = imageFromScreen(s[0] + 0.14f, s[1] - 0.16f)
        val before = cube.pos.copy()
        step(listOf(handPose(pinchPose, target[0], target[1], 0.2f)), 30)
        assertTrue("cube should follow the hand in X (${before.x} -> ${cube.pos.x})", cube.pos.x > before.x + 0.05f)
        assertTrue("cube should follow the hand in Y (${before.y} -> ${cube.pos.y})", cube.pos.y > before.y + 0.12f)
        assertEquals("carrying must not change depth", before.z, cube.pos.z, 0.03f)

        // open the hand -> release
        step(listOf(handPose(openPose, target[0], target[1], 0.2f)), 3)
        assertFalse("opening the fingers releases the cube", cube.grabbed)
        assertEquals("releasing must not spawn another cube", 1, scene.cubes.size)
        val afterRelease = cube.pos.copy()
        step(emptyList(), 40)
        assertTrue("released cube should keep moving under gravity", cube.pos.y < afterRelease.y - 0.05f)
        assertTrue("released cube should settle on the floor", abs(cube.pos.y - (AppConfig.GROUND_Y + cube.half)) < 0.08f)
    }

    @Test
    fun twoHandsSpreadingApart_scalesCubeProportionally() {
        val cube = spawnSettledCube()
        val s = cubeScreen(cube)
        val left = imageFromScreen(s[0] - 0.07f, s[1])
        val right = imageFromScreen(s[0] + 0.07f, s[1])

        val a = handPose(pinchPose, left[0], left[1], 0.2f, slot = 0)
        val b = handPose(pinchPose, right[0], right[1], 0.2f, slot = 1)
        step(listOf(handPose(openPose, left[0], left[1], 0.2f, slot = 0), handPose(openPose, right[0], right[1], 0.2f, slot = 1)), 8)
        step(listOf(a, b), 10)
        assertTrue("both hands pinching the cube should grab it", cube.grabbed)
        val s0 = cube.scale
        val mid0 = cube.pos.copy()

        // spread the hands to twice their initial distance
        val left2 = imageFromScreen(s[0] - 0.14f, s[1])
        val right2 = imageFromScreen(s[0] + 0.14f, s[1])
        step(
            listOf(
                handPose(pinchPose, left2[0], left2[1], 0.2f, slot = 0),
                handPose(pinchPose, right2[0], right2[1], 0.2f, slot = 1)
            ),
            40
        )
        assertEquals("spreading hands 2x should double the scale", 2f, cube.scale / s0, 0.2f)
        assertTrue("midpoint should stay put", (cube.pos.x - mid0.x) * (cube.pos.x - mid0.x) + (cube.pos.y - mid0.y) * (cube.pos.y - mid0.y) < 0.01f)

        // bring the hands closer than the start -> smaller than the initial scale
        val left3 = imageFromScreen(s[0] - 0.035f, s[1])
        val right3 = imageFromScreen(s[0] + 0.035f, s[1])
        step(
            listOf(
                handPose(pinchPose, left3[0], left3[1], 0.2f, slot = 0),
                handPose(pinchPose, right3[0], right3[1], 0.2f, slot = 1)
            ),
            40
        )
        assertEquals("halving the distance should halve the scale", 0.5f, cube.scale / s0, 0.12f)
        assertTrue(cube.scale >= AppConfig.MIN_CUBE_SCALE)

        // releasing both hands keeps the cube where it is
        step(listOf(handPose(openPose, left3[0], left3[1], 0.2f, slot = 0), handPose(openPose, right3[0], right3[1], 0.2f, slot = 1)), 4)
        assertFalse("cube must be released", cube.grabbed)
        assertEquals("scale must be kept after release", 0.5f, cube.scale / s0, 0.12f)
    }

    @Test
    fun secondHandJoiningGrab_enablesScaling_andLeavingItKeepsSingleHandGrab() {
        val cube = spawnSettledCube()
        val s = cubeScreen(cube)
        val img = imageFromScreen(s[0], s[1])
        step(listOf(handPose(openPose, img[0], img[1], 0.2f, slot = 0)), 8)
        step(listOf(handPose(pinchPose, img[0], img[1], 0.2f, slot = 0)), 10)
        assertTrue(cube.grabbed)
        val s0 = cube.scale

        // first hand slides to the left side of the cube (the cube follows it)
        val left = imageFromScreen(s[0] - 0.07f, s[1])
        val right = imageFromScreen(s[0] + 0.07f, s[1])
        val a = handPose(pinchPose, left[0], left[1], 0.2f, slot = 0)
        step(listOf(a), 14)

        // second hand approaches open, then pinches near the cube -> joins the interaction
        step(listOf(a, handPose(openPose, right[0], right[1], 0.2f, slot = 1)), 8)
        val b = handPose(pinchPose, right[0], right[1], 0.2f, slot = 1)
        step(listOf(a, b), 10)
        assertTrue("both hands should now hold the cube", cube.grabbed)

        // spread both hands -> cube grows
        val left2 = imageFromScreen(s[0] - 0.14f, s[1])
        val right2 = imageFromScreen(s[0] + 0.14f, s[1])
        step(
            listOf(
                handPose(pinchPose, left2[0], left2[1], 0.2f, slot = 0),
                handPose(pinchPose, right2[0], right2[1], 0.2f, slot = 1)
            ),
            40
        )
        assertTrue("scale should grow after the second hand joined ($s0 -> ${cube.scale})", cube.scale > s0 * 1.5f)

        // second hand lets go -> the first hand keeps carrying the cube
        val scaleAfter = cube.scale
        step(
            listOf(
                handPose(pinchPose, left2[0], left2[1], 0.2f, slot = 0),
                handPose(openPose, right2[0], right2[1], 0.2f, slot = 1)
            ),
            8
        )
        assertTrue("first hand should still hold the cube", cube.grabbed)
        assertEquals("scale must be preserved when the second hand leaves", scaleAfter, cube.scale, 0.02f)

        val before = cube.pos.copy()
        step(
            listOf(
                handPose(pinchPose, left2[0] + 0.05f, left2[1], 0.2f, slot = 0),
                handPose(openPose, right2[0], right2[1], 0.2f, slot = 1)
            ),
            25
        )
        assertTrue("cube should follow the remaining hand (${before.x} -> ${cube.pos.x})", cube.pos.x > before.x + 0.02f)
    }

    @Test
    fun pushingHandTowardCamera_movesCubeAway_pullingBringsItCloser() {
        val cube = spawnSettledCube()
        val s = cubeScreen(cube)
        val img = imageFromScreen(s[0], s[1])
        step(listOf(handPose(openPose, img[0], img[1], 0.2f)), 6)
        step(listOf(handPose(pinchPose, img[0], img[1], 0.2f)), 10)
        assertTrue(cube.grabbed)
        val z0 = cube.pos.z

        // hand moves toward the camera -> apparent hand span grows -> cube is pushed away
        step(listOf(handPose(pinchPose, img[0], img[1], 0.26f)), 40)
        assertTrue("push should move the cube away from the camera ($z0 -> ${cube.pos.z})", cube.pos.z < z0 - 0.15f)

        // hand pulls back -> cube comes closer
        val z1 = cube.pos.z
        step(listOf(handPose(pinchPose, img[0], img[1], 0.17f)), 40)
        assertTrue("pull should bring the cube closer ($z1 -> ${cube.pos.z})", cube.pos.z > z1 + 0.12f)

        // release after a quick forward thrust -> the cube keeps flying away
        step(listOf(handPose(pinchPose, img[0], img[1], 0.30f)), 12)
        val zBeforeRelease = cube.pos.z
        step(listOf(handPose(openPose, img[0], img[1], 0.30f)), 3)
        assertFalse(cube.grabbed)
        val vz = cube.vel.z
        assertTrue("forward thrust should leave negative Z velocity (got $vz)", vz < -0.5f)
        step(emptyList(), 20)
        assertTrue("cube should continue away after release", cube.pos.z < zBeforeRelease - 0.05f)
    }

    @Test
    fun rotatingHandWhileGrabbing_rotatesCubeInTheSameVisualDirection() {
        val cube = spawnSettledCube()
        val s = cubeScreen(cube)
        val img = imageFromScreen(s[0], s[1])
        step(listOf(handPose(openPose, img[0], img[1], 0.2f)), 6)
        step(listOf(handPose(pinchPose, img[0], img[1], 0.2f)), 10)
        assertTrue(cube.grabbed)
        val q0 = cube.quat.copy()

        val angle = Math.toRadians(30.0).toFloat()
        step(listOf(handPose(pinchPose, img[0], img[1], 0.2f, rotationRad = angle)), 50)

        val dq = cube.quat * q0.conjugate()
        val rotated = 2f * acos(abs(dq.w).coerceIn(0f, 1f))
        assertEquals("cube should rotate by ~30 degrees", angle, rotated, 0.08f)
        assertTrue(
            "clockwise hand rotation (screen) should rotate the cube about -Z (got ${dq.z})",
            dq.z < -0.15f
        )
        assertTrue("rotation should stay close to the view axis", abs(dq.x) < 0.15f && abs(dq.y) < 0.15f)
    }

    @Test
    fun fistHold_deletesOnlyTheSelectedCubeAfterOneSecond() {
        val cube = spawnSettledCube()
        val s = cubeScreen(cube)
        val img = imageFromScreen(s[0], s[1])

        step(listOf(handPose(openPose, img[0], img[1], 0.2f)), 8)
        assertSame(cube, scene.selected)

        // short fist: progress builds up but the cube survives
        step(listOf(handPose(fistPose, img[0], img[1], 0.2f)), 40)
        assertFalse("a 0.67 s fist must not delete the cube", cube.dying)
        assertTrue("fist should not trigger creation or grabbing", !cube.grabbed)

        step(listOf(handPose(fistPose, img[0], img[1], 0.2f)), 30)
        assertTrue("holding the fist for 1 s deletes the selected cube", cube.dying)

        step(emptyList(), 30)
        assertTrue("dissolved cube should be removed from the scene", scene.cubes.isEmpty())
        assertTrue("selection should be cleared", scene.selected == null)
    }

    @Test
    fun resetScene_removesAllCubesAndClearsSelection() {
        spawnSettledCube()
        scene.spawnCubeAtScreen(0.3f, 0.4f)
        scene.spawnCubeAtScreen(0.7f, 0.4f)
        assertEquals(3, scene.cubes.size)
        scene.resetScene()
        step(emptyList(), 30)
        assertTrue(scene.cubes.isEmpty())
        assertTrue(scene.selected == null)
    }

    @Test
    fun pinchOnEmptySpaceAfterReset_createsNewCubeAgain() {
        spawnSettledCube()
        scene.resetScene()
        step(emptyList(), 30)

        val img = imageFromScreen(0.5f, 0.45f)
        step(listOf(handPose(openPose, img[0], img[1], 0.2f)), 6)
        step(listOf(handPose(pinchPose, img[0], img[1], 0.2f)), 10)
        step(listOf(handPose(openPose, img[0], img[1], 0.2f)), 4)
        assertEquals(1, scene.cubes.size)
    }

    @Test
    fun bothOpenPalmsHeldApart_requestsHudToggle() {
        var toggles = 0
        scene.onHudToggleRequested = { toggles++ }
        val left = imageFromScreen(0.25f, 0.5f)
        val right = imageFromScreen(0.75f, 0.5f)
        val hands = listOf(
            handPose(openPose, left[0], left[1], 0.16f, slot = 0),
            handPose(openPose, right[0], right[1], 0.16f, slot = 1)
        )
        step(hands, 30)
        assertEquals("half a second is not enough", 0, toggles)
        step(hands, 50)
        assertEquals("holding both open palms for 1.2 s toggles the UI once", 1, toggles)
        step(hands, 60)
        assertEquals("the pose must not retrigger while held", 1, toggles)
    }
}
