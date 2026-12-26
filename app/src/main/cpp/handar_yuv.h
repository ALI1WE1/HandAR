#pragma once

#include <cstdint>

namespace handar {

// Converts one Android YUV_420_888 camera frame (BT.601 limited range, 8-bit) into an
// RGBA8888 buffer. All plane pointers are direct ByteBuffer addresses; strides are in bytes
// and pixel strides in bytes per sample (1 for planar, 2 for interleaved semi-planar).
// Out-of-gamut results are clamped. The same integer formula is implemented in
// com.handart.ar.core.YuvConverter and both are pinned by the YUV test vector.
void yuvToRgba(const uint8_t* y, int yRowStride, int yPixelStride,
               const uint8_t* u, int uRowStride, int uPixelStride,
               const uint8_t* v, int vRowStride, int vPixelStride,
               int width, int height, uint8_t* rgba, int rgbaRowStride);

}  // namespace handar
