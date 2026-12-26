package com.handart.ar.tracking

/**
 * One detected hand.
 *
 * @param slot stable identity (0 or 1) derived from handedness, so gesture state can be
 *             kept across frames even if MediaPipe reorders its result list.
 * @param landmarks 21 * 3 floats: x, y in normalized upright image coordinates and
 *                  z as relative depth (same scale as x, negative = closer to camera).
 * @param screen 21 * 2 floats: the same landmarks in normalized GL-view coordinates
 *               (u right, v down, 0..1), already rotated and center-cropped for the screen.
 *               Null only in synthetic tests, where landmarks are used as screen coords.
 */
class HandObservation(
    val slot: Int,
    val landmarks: FloatArray,
    val handedness: String,
    val score: Float,
    val screen: FloatArray? = null
)

/**
 * Immutable snapshot of the most recent tracking result.
 *
 * @param imageAspect width / height of the upright camera image the landmarks were detected
 *                    in (needed to keep hand measurements isotropic across the image).
 */
class HandFrame(
    val hands: List<HandObservation>,
    val timestampMs: Long,
    val sequence: Long,
    val imageAspect: Float = 0.75f
)
