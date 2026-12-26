// JNI surface of libhandar_native.so. Kept deliberately thin: the single function maps 1:1
// to a Kotlin external in com.handart.ar.nativecore.NativeCore and allocates nothing.
#include <jni.h>

#include "handar_yuv.h"

namespace {

inline void throwIllegalArgument(JNIEnv* env, const char* message) {
    if (jclass cls = env->FindClass("java/lang/IllegalArgumentException")) {
        env->ThrowNew(cls, message);
    }
}

}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_handart_ar_nativecore_NativeCore_nativeYuvToRgba(JNIEnv* env,
                                                          jobject /*thiz*/,
                                                          jobject yBuffer,
                                                          jint yOffset,
                                                          jint yRowStride,
                                                          jint yPixelStride,
                                                          jobject uBuffer,
                                                          jint uOffset,
                                                          jint uRowStride,
                                                          jint uPixelStride,
                                                          jobject vBuffer,
                                                          jint vOffset,
                                                          jint vRowStride,
                                                          jint vPixelStride,
                                                          jint width,
                                                          jint height,
                                                          jobject outBuffer,
                                                          jint outRowStride) {
    if (yBuffer == nullptr || uBuffer == nullptr || vBuffer == nullptr || outBuffer == nullptr) {
        throwIllegalArgument(env, "buffers must not be null");
        return;
    }
    const auto* y = static_cast<const uint8_t*>(env->GetDirectBufferAddress(yBuffer));
    const auto* u = static_cast<const uint8_t*>(env->GetDirectBufferAddress(uBuffer));
    const auto* v = static_cast<const uint8_t*>(env->GetDirectBufferAddress(vBuffer));
    auto* out = static_cast<uint8_t*>(env->GetDirectBufferAddress(outBuffer));
    if (y == nullptr || u == nullptr || v == nullptr || out == nullptr) {
        throwIllegalArgument(env, "plane buffers must be direct");
        return;
    }
    // The JNI address is the buffer base; Android positions the V plane one byte into the
    // interleaved chroma buffer, so the caller passes each plane's starting offset.
    handar::yuvToRgba(y + yOffset, yRowStride, yPixelStride,
                      u + uOffset, uRowStride, uPixelStride,
                      v + vOffset, vRowStride, vPixelStride,
                      width, height, out, outRowStride);
}

}  // extern "C"
