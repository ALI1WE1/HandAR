package com.handart.ar.tracking

/**
 * One detected hand.
 *
 * @param slot stable identity (0 or 1) derived from handedness, so gesture state can be
 *             kept across frames even if MediaPipe reorders its result list.
 * @param landmarks 21 * 3 floats: x, y in normalized upright image coordinates and
 *                  z as relative depth (same scale as x, negative = closer to camera).
 */
class HandObservation(
    val slot: Int,
    val landmarks: FloatArray,
    val handedness: String,
    val score: Float
)

/** Immutable snapshot of the most recent tracking result. */
class HandFrame(
    val hands: List<HandObservation>,
    val timestampMs: Long,
    val sequence: Long
)
