#include "parametric-eq.h"

#include <jni.h>
#include <algorithm>
#include <cstdint>
#include <new>

namespace {

struct NativeEqInstance {
    ame::eq::ParametricEqEngine engine;
    int32_t encoding = 0;
};

ame::eq::FilterType toFilterType(jint raw) {
    switch (raw) {
        case 1: return ame::eq::FilterType::LowShelf;
        case 2: return ame::eq::FilterType::HighShelf;
        case 0:
        default:
            return ame::eq::FilterType::Peak;
    }
}

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_Akari_NCM_player_core_eq_NativeEqBridge_nativeUpdateGlobalEqConfig(
        JNIEnv* env, jclass,
        jboolean enabled, jdouble preampDb,
        jintArray types, jdoubleArray fcs, jdoubleArray gains, jdoubleArray qs) {
    ame::eq::EqConfig cfg{};
    cfg.enabled = (enabled == JNI_TRUE);
    cfg.preampDb = static_cast<double>(preampDb);
    cfg.bandCount = 0;

    if (types != nullptr && fcs != nullptr && gains != nullptr && qs != nullptr) {
        const jsize nTypes = env->GetArrayLength(types);
        const jsize nFcs = env->GetArrayLength(fcs);
        const jsize nGains = env->GetArrayLength(gains);
        const jsize nQs = env->GetArrayLength(qs);
        const jsize minLen = std::min({nTypes, nFcs, nGains, nQs});
        const int32_t count = std::min<int32_t>(
                std::max<int32_t>(0, static_cast<int32_t>(minLen)),
                ame::eq::kMaxBands);

        if (count > 0) {
            jint* typePtr = env->GetIntArrayElements(types, nullptr);
            jdouble* fcPtr = env->GetDoubleArrayElements(fcs, nullptr);
            jdouble* gainPtr = env->GetDoubleArrayElements(gains, nullptr);
            jdouble* qPtr = env->GetDoubleArrayElements(qs, nullptr);

            if (typePtr && fcPtr && gainPtr && qPtr) {
                cfg.bandCount = count;
                for (int32_t i = 0; i < count; ++i) {
                    cfg.bands[i].type = toFilterType(typePtr[i]);
                    cfg.bands[i].fc = static_cast<double>(fcPtr[i]);
                    cfg.bands[i].gainDb = static_cast<double>(gainPtr[i]);
                    cfg.bands[i].q = static_cast<double>(qPtr[i]);
                }
            }

            if (typePtr) env->ReleaseIntArrayElements(types, typePtr, JNI_ABORT);
            if (fcPtr) env->ReleaseDoubleArrayElements(fcs, fcPtr, JNI_ABORT);
            if (gainPtr) env->ReleaseDoubleArrayElements(gains, gainPtr, JNI_ABORT);
            if (qPtr) env->ReleaseDoubleArrayElements(qs, qPtr, JNI_ABORT);
        }
    }

    ame::eq::GlobalEqStore::instance().update(cfg);
}

JNIEXPORT jlong JNICALL
Java_Akari_NCM_player_core_eq_NativeEqBridge_nativeCreateInstance(JNIEnv*, jclass) {
    auto* inst = new(std::nothrow) NativeEqInstance();
    return reinterpret_cast<jlong>(inst);
}

JNIEXPORT void JNICALL
Java_Akari_NCM_player_core_eq_NativeEqBridge_nativeConfigureInstance(
        JNIEnv*, jclass, jlong handle, jint sampleRate, jint channels, jint encoding) {
    auto* inst = reinterpret_cast<NativeEqInstance*>(handle);
    if (!inst) return;
    inst->encoding = static_cast<int32_t>(encoding);
    inst->engine.configure(static_cast<int32_t>(sampleRate), static_cast<int32_t>(channels));
}

JNIEXPORT void JNICALL
Java_Akari_NCM_player_core_eq_NativeEqBridge_nativeResetInstance(
        JNIEnv*, jclass, jlong handle) {
    auto* inst = reinterpret_cast<NativeEqInstance*>(handle);
    if (!inst) return;
    inst->engine.reset();
}

JNIEXPORT jboolean JNICALL
Java_Akari_NCM_player_core_eq_NativeEqBridge_nativeProcessDirectBuffer(
        JNIEnv* env, jclass, jlong handle, jobject input, jobject output, jint byteCount) {
    auto* inst = reinterpret_cast<NativeEqInstance*>(handle);
    if (!inst || !input || !output || byteCount <= 0) return JNI_FALSE;

    const auto* src = static_cast<const uint8_t*>(env->GetDirectBufferAddress(input));
    auto* dst = static_cast<uint8_t*>(env->GetDirectBufferAddress(output));
    if (!src || !dst) return JNI_FALSE;

    const jlong inCap = env->GetDirectBufferCapacity(input);
    const jlong outCap = env->GetDirectBufferCapacity(output);
    if (inCap < byteCount || outCap < byteCount) return JNI_FALSE;

    inst->engine.syncFromGlobal();
    return inst->engine.processPcmBuffer(
                   inst->encoding, src, dst, static_cast<int32_t>(byteCount))
                   ? JNI_TRUE
                   : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_Akari_NCM_player_core_eq_NativeEqBridge_nativeProcessByteArray(
        JNIEnv* env, jclass, jlong handle, jbyteArray input, jbyteArray output, jint byteCount) {
    auto* inst = reinterpret_cast<NativeEqInstance*>(handle);
    if (!inst || !input || !output || byteCount <= 0) return JNI_FALSE;

    if (env->GetArrayLength(input) < byteCount || env->GetArrayLength(output) < byteCount) {
        return JNI_FALSE;
    }

    inst->engine.syncFromGlobal();
    if (!inst->engine.isEnabled()) {
        return JNI_FALSE;
    }

    const bool sameArray = (env->IsSameObject(input, output) == JNI_TRUE);
    if (sameArray) {
        jbyte* buf = env->GetByteArrayElements(output, nullptr);
        if (!buf) return JNI_FALSE;
        const bool processed = inst->engine.processPcmBuffer(
                inst->encoding,
                reinterpret_cast<const uint8_t*>(buf),
                reinterpret_cast<uint8_t*>(buf),
                static_cast<int32_t>(byteCount));
        env->ReleaseByteArrayElements(output, buf, processed ? 0 : JNI_ABORT);
        return processed ? JNI_TRUE : JNI_FALSE;
    }

    jbyte* src = env->GetByteArrayElements(input, nullptr);
    if (!src) return JNI_FALSE;
    jbyte* dst = env->GetByteArrayElements(output, nullptr);
    if (!dst) {
        env->ReleaseByteArrayElements(input, src, JNI_ABORT);
        return JNI_FALSE;
    }

    const bool processed = inst->engine.processPcmBuffer(
            inst->encoding,
            reinterpret_cast<const uint8_t*>(src),
            reinterpret_cast<uint8_t*>(dst),
            static_cast<int32_t>(byteCount));

    env->ReleaseByteArrayElements(input, src, JNI_ABORT);
    env->ReleaseByteArrayElements(output, dst, processed ? 0 : JNI_ABORT);
    return processed ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_Akari_NCM_player_core_eq_NativeEqBridge_nativeDestroyInstance(
        JNIEnv*, jclass, jlong handle) {
    auto* inst = reinterpret_cast<NativeEqInstance*>(handle);
    delete inst;
}

} // extern "C"
