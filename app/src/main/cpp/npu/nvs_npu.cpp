// SPDX-License-Identifier: GPL-3.0-only
// Adapted from cwuom/neri-vocal-separation f957f88, npu/ (2026-12-28).
// Android changes: use the packaged ggml Hexagon registry, no ggml CPU backend.
//
// The Kotlin class is NpuVocalNativeBridge. The handle is used only on the inference thread.
// On error returns 0 / false and logs the reason; the app falls back to CPU.

#include "net.h"
extern "C" ggml_backend_reg_t ggml_backend_hexagon_reg(void);

#include <android/log.h>
#include <jni.h>

#include <cstdlib>
#include <exception>
#include <memory>
#include <mutex>

#define LOG(level, ...) __android_log_print(ANDROID_LOG_##level, "NERI-Karaoke-NPU", __VA_ARGS__)

namespace {

// some backend errors go to the log callback, others abort the process; the app's failure marker covers the latter
void forward_log(ggml_log_level level, const char * text, void *) {
    if (level == GGML_LOG_LEVEL_ERROR) LOG(ERROR, "%s", text);
    else if (level == GGML_LOG_LEVEL_WARN) LOG(WARN, "%s", text);
}

std::string text_of(JNIEnv * env, jstring s) {
    const char * c = env->GetStringUTFChars(s, nullptr);
    std::string r = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return r;
}

// env vars must be set before the backend is first registered, and only once per process
ggml_backend_dev_t npu_device(const std::string & directory) {
    static std::once_flag once;
    std::call_once(once, [&] {
        const char *system_path=getenv("ADSP_LIBRARY_PATH");
        std::string paths=directory+";"+(system_path?system_path:"/vendor/lib/rfsa/adsp;/vendor/dsp;/dsp");
        setenv("ADSP_LIBRARY_PATH", paths.c_str(), 1);
        setenv("GGML_HEXAGON_POWER_MODE","sustained_high_performance",0);
        setenv("GGML_HEXAGON_LIBHTP_DIR", directory.c_str(), 1);
        ggml_log_set(forward_log, nullptr);
    });
    auto reg=ggml_backend_hexagon_reg();
    if (!reg || !ggml_backend_reg_dev_count(reg)) return nullptr;
    return ggml_backend_reg_dev_get(reg,0);
}

}  // namespace

extern "C" {

static const char *reason="驱动未初始化";
JNIEXPORT jstring JNICALL Java_moe_ouom_neriplayer_core_player_karaoke_engine_NpuVocalNativeBridge_lastError(JNIEnv *env,jclass){
    return env->NewStringUTF(reason);
}

JNIEXPORT jlong JNICALL Java_moe_ouom_neriplayer_core_player_karaoke_engine_NpuVocalNativeBridge_nativeOpen(
    JNIEnv * env, jclass, jstring directory, jstring model, jint bins, jint frames) {
    try {
        reason="Hexagon 驱动不可用，检查系统 DSP 支持";
        ggml_backend_dev_t dev = npu_device(text_of(env, directory));
        if (!dev) { LOG(ERROR, "no NPU device"); return 0; }
        reason="NPU 权重加载失败，检查可用内存";
        auto s = std::make_unique<Session>();
        if (!s->open(text_of(env, model), dev, GGML_TYPE_F16, 1)) { LOG(ERROR, "open failed: %s", s->net.error.c_str()); return 0; }
        if (s->net.bins - 1 != bins || s->net.frames != frames) { LOG(ERROR, "model is %lld x %lld", (long long) s->net.bins - 1, (long long) s->net.frames); return 0; }
        reason="驱动不支持模型的部分运算";
        const auto bad = s->unsupported();
        if (!bad.empty()) { LOG(ERROR, "%zu unsupported operations, first %s", bad.size(), bad.begin()->first.c_str()); return 0; }
        reason="Hexagon 计算内存不足";
        if (!s->reserve()) { LOG(ERROR, "reserve failed: %s", s->net.error.c_str()); return 0; }
        reason="Hexagon 推理执行失败";
        LOG(INFO, "ready: weights %zu MB, graph %zu MB", s->weight_bytes() >> 20, s->graph_bytes() >> 20);
        return reinterpret_cast<jlong>(s.release());
    } catch (const std::exception & e) {
        LOG(ERROR, "open failed: %s", e.what());
        return 0;
    }
}

JNIEXPORT jboolean JNICALL Java_moe_ouom_neriplayer_core_player_karaoke_engine_NpuVocalNativeBridge_nativeRun(
    JNIEnv * env, jclass, jlong handle, jobject input, jobject output) {
    auto * s = reinterpret_cast<Session *>(handle);
    auto * x = static_cast<const float *>(env->GetDirectBufferAddress(input));
    auto * y = static_cast<float *>(env->GetDirectBufferAddress(output));
    // the buffer is a FloatBuffer, capacity counted in elements
    if (!s || !x || !y || env->GetDirectBufferCapacity(input) < s->floats() || env->GetDirectBufferCapacity(output) < s->floats()) return JNI_FALSE;
    try {
        if (s->run(x, y)) return JNI_TRUE;
        LOG(ERROR, "run failed: %s", s->net.error.c_str());
    } catch (const std::exception & e) {
        LOG(ERROR, "run failed: %s", e.what());
    }
    return JNI_FALSE;
}

JNIEXPORT void JNICALL Java_moe_ouom_neriplayer_core_player_karaoke_engine_NpuVocalNativeBridge_nativeClose(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<Session *>(handle);
}

}
