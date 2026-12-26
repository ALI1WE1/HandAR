// JNI surface of libhandar_native.so. Kept deliberately thin: every function maps 1:1 to a
// Kotlin external in com.handart.ar.nativecore.NativeCore and does no allocation of its own.
#include <jni.h>

#include "handar_mesh.h"
#include "handar_physics.h"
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
Java_com_handart_ar_nativecore_NativeCore_nativePhysicsStep(JNIEnv* env,
                                                            jobject /*thiz*/,
                                                            jfloatArray state,
                                                            jint count,
                                                            jint heldIndex,
                                                            jfloat dt,
                                                            jfloatArray params) {
    if (state == nullptr || params == nullptr) {
        throwIllegalArgument(env, "state/params must not be null");
        return;
    }
    const jsize stateLen = env->GetArrayLength(state);
    const jsize paramLen = env->GetArrayLength(params);
    if (stateLen < count * handar::kCubeStride || paramLen < handar::kPhysicsParamCount) {
        throwIllegalArgument(env, "state/params buffer too small");
        return;
    }

    jfloat* statePtr = env->GetFloatArrayElements(state, nullptr);
    jfloat* paramPtr = env->GetFloatArrayElements(params, nullptr);
    if (statePtr == nullptr || paramPtr == nullptr) {
        if (statePtr != nullptr) env->ReleaseFloatArrayElements(state, statePtr, JNI_ABORT);
        if (paramPtr != nullptr) env->ReleaseFloatArrayElements(params, paramPtr, JNI_ABORT);
        return;
    }

    handar::physicsStep(statePtr, count, heldIndex, dt, paramPtr);

    // 0 = copy the result back into the Java array and free the native buffer.
    env->ReleaseFloatArrayElements(state, statePtr, 0);
    env->ReleaseFloatArrayElements(params, paramPtr, JNI_ABORT);
}

JNIEXPORT jint JNICALL
Java_com_handart_ar_nativecore_NativeCore_nativeFillCubeMesh(JNIEnv* env,
                                                             jobject /*thiz*/,
                                                             jfloat eps,
                                                             jint latSegments,
                                                             jint lonSegments,
                                                             jfloatArray vertices,
                                                             jshortArray indices) {
    if (vertices == nullptr || indices == nullptr) {
        throwIllegalArgument(env, "vertices/indices must not be null");
        return -1;
    }
    const handar::MeshSizes sizes = handar::cubeMeshSizes(latSegments, lonSegments);
    if (env->GetArrayLength(vertices) < sizes.vertexCount * 8 ||
        env->GetArrayLength(indices) < sizes.indexCount) {
        throwIllegalArgument(env, "mesh buffers too small for the requested tessellation");
        return -1;
    }

    jfloat* vertexPtr = env->GetFloatArrayElements(vertices, nullptr);
    jshort* indexPtr = env->GetShortArrayElements(indices, nullptr);
    if (vertexPtr == nullptr || indexPtr == nullptr) {
        if (vertexPtr != nullptr) env->ReleaseFloatArrayElements(vertices, vertexPtr, JNI_ABORT);
        if (indexPtr != nullptr) env->ReleaseShortArrayElements(indices, indexPtr, JNI_ABORT);
        return -1;
    }

    const int written = handar::buildCubeMesh(
        eps,
        latSegments,
        lonSegments,
        vertexPtr,
        static_cast<int>(sizes.vertexCount * 8),
        reinterpret_cast<unsigned short*>(indexPtr),
        static_cast<int>(sizes.indexCount));

    env->ReleaseFloatArrayElements(vertices, vertexPtr, 0);
    env->ReleaseShortArrayElements(indices, indexPtr, 0);
    return written;
}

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
