package com.handart.ar.ui

/** Immutable per-frame HUD state published by the scene and drawn by [HudOverlayView]. */
data class HudCursor(
    /** Index fingertip position in normalized screen coordinates. */
    val cursorU: Float,
    val cursorV: Float,
    val pinching: Boolean,
    /** 0 = fingers apart, 1 = fully pinched. */
    val pinchStrength: Float,
    val grabbing: Boolean,
    val grabColor: Int,
    val fistActive: Boolean,
    val fistProgress: Float,
    val open: Boolean
)

data class HudSnapshot(
    val cursors: List<HudCursor> = emptyList(),
    val fps: Int = 0,
    val handCount: Int = 0,
    val cubeCount: Int = 0,
    val selectedId: Int = -1,
    val selectedColor: Int = 0
)
