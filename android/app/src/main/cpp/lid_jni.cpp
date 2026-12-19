// Spoken language identification (altslate/indic-spoken-lid-small, int8 ONNX) for iTantra.
//
// The model runs on the ONNX Runtime that sherpa-onnx already ships in the APK (libonnxruntime.so): the C API is
// looked up at run time with dlopen/dlsym, so no second copy of ONNX Runtime is needed. Features (Whisper log-mel,
// 80 x 400) are computed in Kotlin (WhisperMel.kt); this file only runs the network.
#include <jni.h>
#include <dlfcn.h>
#include <android/log.h>
#include <mutex>
#include <string>
#include <vector>

#include "onnxruntime_c_api.h"

#define LOG_TAG "Lid"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

const OrtApi* ortApi() {
    static const OrtApi* api = []() -> const OrtApi* {
        void* h = dlopen("libonnxruntime.so", RTLD_NOW);
        if (!h) { LOGE("dlopen libonnxruntime.so: %s", dlerror()); return nullptr; }
        using GetApiBase = const OrtApiBase* (*)();
        auto getBase = reinterpret_cast<GetApiBase>(dlsym(h, "OrtGetApiBase"));
        if (!getBase) { LOGE("OrtGetApiBase not found"); return nullptr; }
        const OrtApiBase* base = getBase();
        // Ask for the newest API this header knows, then older ones: only long-stable functions are used here.
        for (uint32_t v = ORT_API_VERSION; v >= 10; --v) {
            if (const OrtApi* a = base->GetApi(v)) return a;
        }
        LOGE("no usable ONNX Runtime API version");
        return nullptr;
    }();
    return api;
}

std::string g_error;

bool ok(OrtStatus* s) {
    if (!s) return true;
    g_error = ortApi()->GetErrorMessage(s);
    LOGE("%s", g_error.c_str());
    ortApi()->ReleaseStatus(s);
    return false;
}

struct Lid {
    OrtEnv* env = nullptr;
    OrtSession* session = nullptr;
    OrtMemoryInfo* mem = nullptr;
    std::mutex mutex;
    ~Lid() {
        const OrtApi* a = ortApi();
        if (!a) return;
        if (session) a->ReleaseSession(session);
        if (mem) a->ReleaseMemoryInfo(mem);
        if (env) a->ReleaseEnv(env);
    }
};

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_itantra_app_speech_LidNative_nativeInit(JNIEnv* env, jclass, jbyteArray jModel, jint threads) {
    const OrtApi* a = ortApi();
    if (!a) { g_error = "ONNX Runtime not available"; return 0; }
    std::vector<uint8_t> model(size_t(env->GetArrayLength(jModel)));
    env->GetByteArrayRegion(jModel, 0, jsize(model.size()), reinterpret_cast<jbyte*>(model.data()));

    auto* lid = new Lid();
    OrtSessionOptions* opts = nullptr;
    bool good = ok(a->CreateEnv(ORT_LOGGING_LEVEL_WARNING, "itantra-lid", &lid->env)) &&
                ok(a->CreateSessionOptions(&opts)) &&
                ok(a->SetIntraOpNumThreads(opts, threads > 0 ? threads : 1)) &&
                ok(a->SetSessionGraphOptimizationLevel(opts, ORT_ENABLE_ALL)) &&
                ok(a->CreateSessionFromArray(lid->env, model.data(), model.size(), opts, &lid->session)) &&
                ok(a->CreateCpuMemoryInfo(OrtArenaAllocator, OrtMemTypeDefault, &lid->mem));
    if (opts) a->ReleaseSessionOptions(opts);
    if (!good) { delete lid; return 0; }
    return reinterpret_cast<jlong>(lid);
}

JNIEXPORT void JNICALL
Java_com_itantra_app_speech_LidNative_nativeRelease(JNIEnv*, jclass, jlong handle) {
    delete reinterpret_cast<Lid*>(handle);
}

JNIEXPORT jstring JNICALL
Java_com_itantra_app_speech_LidNative_nativeLastError(JNIEnv* env, jclass) {
    return env->NewStringUTF(g_error.c_str());
}

// features: 80 x 400 log-mel (row-major, mel bin first); nFrames: valid encoder positions. Returns the 14 logits.
JNIEXPORT jfloatArray JNICALL
Java_com_itantra_app_speech_LidNative_nativeRun(JNIEnv* env, jclass, jlong handle, jfloatArray jFeatures, jlong nFrames) {
    auto* lid = reinterpret_cast<Lid*>(handle);
    const OrtApi* a = ortApi();
    if (!lid || !a) return nullptr;
    std::lock_guard<std::mutex> lock(lid->mutex);

    std::vector<float> feats(size_t(env->GetArrayLength(jFeatures)));
    if (feats.size() != 80 * 400) { g_error = "expected 80x400 features"; return nullptr; }
    env->GetFloatArrayRegion(jFeatures, 0, jsize(feats.size()), feats.data());
    int64_t frames = nFrames;

    const int64_t featShape[3] = {1, 80, 400};
    const int64_t framesShape[1] = {1};
    OrtValue* inputs[2] = {nullptr, nullptr};
    OrtValue* output = nullptr;
    jfloatArray result = nullptr;
    const char* inNames[2] = {"input_features", "n_frames"};
    const char* outNames[1] = {"logits"};

    if (ok(a->CreateTensorWithDataAsOrtValue(lid->mem, feats.data(), feats.size() * sizeof(float), featShape, 3,
                                             ONNX_TENSOR_ELEMENT_DATA_TYPE_FLOAT, &inputs[0])) &&
        ok(a->CreateTensorWithDataAsOrtValue(lid->mem, &frames, sizeof(int64_t), framesShape, 1,
                                             ONNX_TENSOR_ELEMENT_DATA_TYPE_INT64, &inputs[1])) &&
        ok(a->Run(lid->session, nullptr, inNames, inputs, 2, outNames, 1, &output))) {
        float* logits = nullptr;
        OrtTensorTypeAndShapeInfo* info = nullptr;
        size_t count = 0;
        if (ok(a->GetTensorMutableData(output, reinterpret_cast<void**>(&logits))) &&
            ok(a->GetTensorTypeAndShape(output, &info)) && ok(a->GetTensorShapeElementCount(info, &count))) {
            result = env->NewFloatArray(jsize(count));
            if (result) env->SetFloatArrayRegion(result, 0, jsize(count), logits);
        }
        if (info) a->ReleaseTensorTypeAndShapeInfo(info);
    }
    for (OrtValue* v : inputs) if (v) a->ReleaseValue(v);
    if (output) a->ReleaseValue(output);
    return result;
}

}  // extern "C"
