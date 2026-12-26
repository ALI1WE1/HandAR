package com.handart.ar.core

/**
 * Central tuning file. Everything that affects the "feel" of the app lives here
 * so it can be adjusted without touching the logic.
 */
object AppConfig {

    // ---------------------------------------------------------------- tracking
    const val MODEL_ASSET = "hand_landmarker.task"
    const val MAX_HANDS = 2
    const val ANALYSIS_WIDTH = 640
    const val ANALYSIS_HEIGHT = 480
    const val ANALYSIS_FPS_NORMAL = 24
    const val ANALYSIS_FPS_LOW_POWER = 15

    // ---------------------------------------------------------- virtual camera
    /** Vertical field of view used for the virtual pinhole camera. */
    const val FOV_Y_DEG = 62f

    /** Real-world distance (meters) between wrist and middle-finger MCP, used to estimate hand depth. */
    const val HAND_SPAN_METERS = 0.085f
    const val HAND_DEPTH_MIN = 0.22f
    const val HAND_DEPTH_MAX = 1.6f

    // ------------------------------------------------------------------- scene
    const val MAX_CUBES = 16
    const val DEFAULT_CUBE_EDGE = 0.24f
    const val MIN_CUBE_SCALE = 0.35f
    const val MAX_CUBE_SCALE = 3.2f
    /** Depth (world units) at which new cubes are spawned. */
    const val SPAWN_DEPTH = 1.15f
    const val GROUND_Y = -0.45f
    const val GRAVITY = -6.0f
    const val RESTITUTION = 0.38f
    const val COLLISION_RESTITUTION = 0.35f
    const val LINEAR_DAMPING = 0.30f
    const val ANGULAR_DAMPING = 0.90f
    const val SPAWN_DURATION = 0.42f
    const val DIE_DURATION = 0.28f
    const val WORLD_X_LIMIT = 2.8f
    const val WORLD_Y_LIMIT = 3.2f
    const val WORLD_Z_NEAR = -0.32f
    const val WORLD_Z_FAR = -4.8f

    // ---------------------------------------------------------------- AR space
    /** Closest / farthest distance (meters) a grabbed cube can be pushed along the view ray. */
    const val AR_MIN_DIST = 0.30f
    const val AR_MAX_DIST = 4.5f
    /**
     * AR rigid-body tuning: cubes are anchored in the real world (no gravity, no floor), a
     * thrown cube glides briefly and stops thanks to the stronger damping, and the world
     * bounds are pushed far away so nothing gets clamped inside a room.
     */
    const val AR_GRAVITY = 0f
    const val AR_GROUND_Y = -1000f
    const val AR_LINEAR_DAMPING = 4.5f
    const val AR_ANGULAR_DAMPING = 3.0f
    const val AR_WORLD_LIMIT = 1000f

    // ------------------------------------------------------------------- ARCore
    /** Near / far clip planes (meters) for the ARCore projection matrix. */
    const val AR_NEAR = 0.05f
    const val AR_FAR = 60f

    // ---------------------------------------------------------------- gestures
    /** Pinch starts when thumb-tip/index-tip distance / hand-size drops below this. */
    const val PINCH_ON = 0.42f
    /** Pinch ends when the ratio rises above this (hysteresis). */
    const val PINCH_OFF = 0.62f
    const val FIST_HOLD_SECONDS = 1.0f
    const val HUD_TOGGLE_HOLD_SECONDS = 1.2f
    /** How strongly forward/backward hand motion moves the held cube in depth. */
    const val DEPTH_PUSH_GAIN = 2.6f
    const val RELEASE_VELOCITY_GAIN = 1.0f
    const val MAX_RELEASE_SPEED = 7.5f
    const val MAX_ANGULAR_SPEED = 9.0f
    const val PICK_EXTRA_MARGIN = 0.035f
    /** Minimum normalized screen distance between both hands for the "show UI" pose. */
    const val HUD_POSE_MIN_SPREAD = 0.30f

    // ----------------------------------------------------------------- palette
    /** sRGB palette used for newly spawned cubes. */
    val PALETTE: Array<FloatArray> = arrayOf(
        floatArrayOf(0.36f, 0.86f, 1.00f), // cyan
        floatArrayOf(0.64f, 0.55f, 1.00f), // violet
        floatArrayOf(1.00f, 0.44f, 0.62f), // pink
        floatArrayOf(1.00f, 0.72f, 0.30f), // amber
        floatArrayOf(0.34f, 0.95f, 0.66f), // mint
        floatArrayOf(0.96f, 0.94f, 0.90f)  // pearl
    )
}
