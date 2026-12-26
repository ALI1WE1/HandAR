#include "handar_yuv.h"

namespace handar {
namespace {

inline uint8_t clampByte(int value) {
    return static_cast<uint8_t>(value < 0 ? 0 : (value > 255 ? 255 : value));
}

}  // namespace

void yuvToRgba(const uint8_t* y, int yRowStride, int yPixelStride,
               const uint8_t* u, int uRowStride, int uPixelStride,
               const uint8_t* v, int vRowStride, int vPixelStride,
               int width, int height, uint8_t* rgba, int rgbaRowStride) {
    if (y == nullptr || u == nullptr || v == nullptr || rgba == nullptr) return;
    if (width <= 0 || height <= 0) return;

    for (int row = 0; row < height; ++row) {
        const uint8_t* yRow = y + row * yRowStride;
        // 4:2:0 -> chroma rows are half resolution; integer division keeps luma and chroma aligned.
        const uint8_t* uRow = u + (row >> 1) * uRowStride;
        const uint8_t* vRow = v + (row >> 1) * vRowStride;
        uint8_t* outRow = rgba + row * rgbaRowStride;
        for (int col = 0; col < width; ++col) {
            const int yv = static_cast<int>(yRow[col * yPixelStride]);
            const int uv = static_cast<int>(uRow[(col >> 1) * uPixelStride]);
            const int vv = static_cast<int>(vRow[(col >> 1) * vPixelStride]);
            const int c = yv - 16;
            const int d = uv - 128;
            const int e = vv - 128;
            uint8_t* px = outRow + col * 4;
            px[0] = clampByte((298 * c + 409 * e + 128) >> 8);
            px[1] = clampByte((298 * c - 100 * d - 208 * e + 128) >> 8);
            px[2] = clampByte((298 * c + 516 * d + 128) >> 8);
            px[3] = 255;
        }
    }
}

}  // namespace handar
