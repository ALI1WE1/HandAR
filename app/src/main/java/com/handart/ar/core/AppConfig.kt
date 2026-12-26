package com.handart.ar.core

/**
 * Central tuning file. Everything that affects the "feel" of the app lives here so it can be
 * adjusted without touching the logic.
 */
object AppConfig {

    // ---------------------------------------------------------------- tracking
    const val MODEL_ASSET = "hand_landmarker.task"
    const val MAX_HANDS = 2

    /** Hand-tracking inference rate. The UI still runs at display refresh rate (see HandSmoother). */
    const val ANALYSIS_FPS_NORMAL = 30
    const val ANALYSIS_FPS_LOW_POWER = 20

    // ------------------------------------------------------------- smoothing
    // One-Euro filter: low latency at rest, responsive during fast motion.
    // Units: cutoff in Hz, beta in 1/px (or 1/normalized-unit) of the derivative.
    const val SKELETON_MIN_CUTOFF = 1.1f
    const val SKELETON_BETA = 0.004f
    const val CURSOR_MIN_CUTOFF = 1.6f
    const val CURSOR_BETA = 0.010f
    const val FILTER_D_CUTOFF = 1.0f

    /** A hand missing for longer than this is treated as gone and its filters are reset. */
    const val HAND_LOST_SECONDS = 0.35f

    // --------------------------------------------------------------- gestures
    /** Pinch starts below [PINCH_ON] and ends above [PINCH_OFF] (hysteresis on 4<->8 distance / palm). */
    const val PINCH_ON = 0.45f
    const val PINCH_OFF = 0.65f
    /** Consecutive frames a pinch change must hold before it is accepted. */
    const val PINCH_STABLE_FRAMES = 2
    /** Movement (px) after which a held pinch becomes a drag/scroll instead of a tap. */
    const val DRAG_THRESHOLD_PX = 10f
    /** How long a fist must be held to toggle play/pause. */
    const val FIST_HOLD_SECONDS = 0.65f
    /** How long two spread open palms must be held to show/hide the window. */
    const val TWO_PALM_HOLD_SECONDS = 1.0f

    /**
     * The virtual cursor amplifies hand movement around the screen centre so the edges are
     * reachable without leaving the camera view. The skeleton itself stays glued to the hand.
     */
    const val CURSOR_GAIN = 1.35f

    // ---------------------------------------------------------------- window
    const val YOUTUBE_URL = "https://m.youtube.com"
    const val WINDOW_WIDTH_FRACTION = 0.92f
    const val WINDOW_HEIGHT_FRACTION = 0.58f
    const val WINDOW_MIN_WIDTH_DP = 260
    const val WINDOW_MIN_HEIGHT_DP = 220
    const val TITLE_BAR_HEIGHT_DP = 46
    const val RESIZE_HANDLE_DP = 44
}
