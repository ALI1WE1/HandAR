// Host-side test for the native core. Compiles the exact same C++ source that the NDK builds
// into libhandar_native.so and checks the YUV_420_888 -> RGBA conversion against the same
// reference vector used by the Kotlin fallback test (YuvConverterTest).
//
// Run with ./tests/run_host_test.sh from app/src/main/cpp (g++/clang++ only, no NDK).
#include <cstdint>
#include <iostream>
#include <string>

#include "handar_yuv.h"

namespace {

int g_failures = 0;

void fail(const std::string& message) {
    std::cerr << "  FAIL: " << message << "\n";
    ++g_failures;
}

void testYuv() {
    // 4x2 semi-planar frame (U/V interleaved, pixel stride 2) with two 2x2 chroma blocks.
    constexpr int kWidth = 4;
    constexpr int kHeight = 2;
    const uint8_t y[kWidth * kHeight] = {16, 128, 235, 64, 100, 150, 50, 200};
    const uint8_t u[kWidth] = {128, 0, 200, 0};
    // Each plane pointer starts at its first sample (Android gives V an offset into the interleaved buffer).
    const uint8_t v[kWidth] = {128, 0, 60, 0};
    const uint8_t expected[kWidth * kHeight * 4] = {
        0, 0, 0, 255, 130, 130, 130, 255, 146, 255, 255, 255, 0, 83, 201, 255,
        98, 98, 98, 255, 156, 156, 156, 255, 0, 67, 185, 255, 106, 241, 255, 255};

    uint8_t out[kWidth * kHeight * 4] = {0};
    handar::yuvToRgba(y, kWidth, 1, u, kWidth, 2, v, kWidth, 2, kWidth, kHeight, out, kWidth * 4);

    for (int i = 0; i < kWidth * kHeight * 4; ++i) {
        if (out[i] != expected[i]) {
            fail("yuv byte " + std::to_string(i) + ": native=" + std::to_string(out[i]) +
                 " expected=" + std::to_string(expected[i]));
            return;
        }
    }
    std::cout << "yuv: " << kWidth * kHeight << " pixels match the reference vector\n";
}

}  // namespace

int main() {
    testYuv();
    if (g_failures > 0) {
        std::cerr << g_failures << " check(s) failed\n";
        return 1;
    }
    std::cout << "all native checks passed\n";
    return 0;
}
