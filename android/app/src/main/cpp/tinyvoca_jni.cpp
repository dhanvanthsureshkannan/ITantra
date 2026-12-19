// JNI bridge: Kotlin <-> Tiny Voca Indic 30M (ggml) + its m22 front end (eSpeak NG loaded at run time).
// The reading logic mirrors speak_text() in Tiny Voca's cpp/src/main.cpp (tiny_voca.infer.speak_text):
// sentences, a full stop added when missing, too-long pieces cut after commas or halved, peak limited to 0.99.
#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <cmath>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "espeak.h"
#include "m22_frontend.h"
#include "tts.h"

#define LOG_TAG "TinyVoca"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
const float PEAK = 0.99f;

struct Engine {
    std::unique_ptr<Espeak> espeak;
    std::unique_ptr<TtsModel> model;
    std::unique_ptr<M22Frontend> frontend;
    std::string espeakError;
    std::mutex mutex;   // one synthesis at a time per engine
};

std::string g_lastError;
std::mutex g_errorMutex;

void setError(const std::string& e) {
    std::lock_guard<std::mutex> lock(g_errorMutex);
    g_lastError = e;
    LOGE("%s", e.c_str());
}

std::string str(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

int indexOf(const std::vector<std::string>& v, const std::string& x) {
    const auto it = std::find(v.begin(), v.end(), x);
    return it == v.end() ? -1 : int(it - v.begin());
}
}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_itantra_app_speech_TinyVocaNative_nativeInit(JNIEnv* env, jclass, jstring jModel, jstring jEspeakLib,
                                                       jstring jEspeakData, jint threads) {
    auto e = std::make_unique<Engine>();
    try {
        e->espeak = std::make_unique<Espeak>(str(env, jEspeakLib), str(env, jEspeakData));
        LOGI("eSpeak NG %s loaded", e->espeak->version().c_str());
    } catch (const std::exception& ex) {
        // Hindi, Gujarati and Marathi do not need eSpeak: keep going without it.
        e->espeakError = ex.what();
        e->espeak.reset();
        LOGE("eSpeak NG unavailable: %s", ex.what());
    }
    try {
        e->model = TtsModel::load(str(env, jModel), std::max(1, int(threads)));
        e->frontend = std::make_unique<M22Frontend>(e->espeak.get(), e->model->symbols(), e->model->languages());
        LOGI("Tiny Voca loaded: %d Hz, %zu weight bytes", e->model->sample_rate(), e->model->weight_bytes());
    } catch (const std::exception& ex) {
        setError(std::string("TTS model failed to load: ") + ex.what());
        return 0;
    }
    return reinterpret_cast<jlong>(e.release());
}

JNIEXPORT void JNICALL
Java_com_itantra_app_speech_TinyVocaNative_nativeRelease(JNIEnv*, jclass, jlong handle) {
    delete reinterpret_cast<Engine*>(handle);
}

JNIEXPORT jint JNICALL
Java_com_itantra_app_speech_TinyVocaNative_nativeSampleRate(JNIEnv*, jclass, jlong handle) {
    auto* e = reinterpret_cast<Engine*>(handle);
    return e && e->model ? e->model->sample_rate() : 24000;
}

JNIEXPORT jboolean JNICALL
Java_com_itantra_app_speech_TinyVocaNative_nativeHasEspeak(JNIEnv*, jclass, jlong handle) {
    auto* e = reinterpret_cast<Engine*>(handle);
    return e && e->espeak ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_itantra_app_speech_TinyVocaNative_nativeLastError(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> lock(g_errorMutex);
    return env->NewStringUTF(g_lastError.c_str());
}

// Returns mono float PCM at nativeSampleRate(), or null when nothing could be read.
JNIEXPORT jfloatArray JNICALL
Java_com_itantra_app_speech_TinyVocaNative_nativeSynthesize(JNIEnv* env, jclass, jlong handle, jstring jText,
                                                            jstring jLang, jstring jVoice, jstring jStyle, jfloat speed, jlong seed) {
    auto* e = reinterpret_cast<Engine*>(handle);
    if (!e || !e->model) { setError("TTS engine not loaded"); return nullptr; }
    std::lock_guard<std::mutex> lock(e->mutex);

    const std::string text = str(env, jText), lang = str(env, jLang);
    const std::string styleName = str(env, jStyle).empty() ? "neutral" : str(env, jStyle);
    // The front end reads the text as [lang]; [voice] picks the speaker (English uses an Indian voice).
    const std::string voiceLang = str(env, jVoice).empty() ? lang : str(env, jVoice);
    const int voice = indexOf(e->model->voices(), voiceLang + "_f");
    const int style = std::max(0, indexOf(e->model->styles(), styleName));
    if (voice < 0) { setError("no voice for language " + voiceLang); return nullptr; }
    if (!M22Frontend::has_language(lang)) { setError("front end has no language " + lang); return nullptr; }

    const int limit = e->model->max_tokens() - 12;
    std::vector<std::vector<float>> waves;
    std::function<void(const std::string&, int)> read = [&](const std::string& piece, int depth) {
        M22Phonemized p;
        try {
            p = e->frontend->phonemize(piece, lang);
        } catch (const M22NothingToPronounce&) {
            return;
        }
        if (int(p.ids.size()) <= limit) {
            try {
                TtsOptions o;
                o.style = style;
                o.voice = voice;
                o.langs = p.langs.data();
                o.speed = std::clamp(float(speed), 0.5f, 2.0f);
                o.seed = uint64_t(seed) + waves.size();
                waves.push_back(e->model->synthesize(p.ids, p.stress, o));
                return;
            } catch (const UtteranceTooLong&) {}
        }
        if (depth > 8) return;
        for (const auto& part : m22_shorter(piece)) read(part, depth + 1);
    };
    for (const auto& sentence : m22_sentences(m22_finished(text))) {
        try {
            read(sentence, 0);
        } catch (const std::exception& ex) {
            // Skip a sentence the front end cannot read (e.g. digits in a Hindi-rules language); keep the rest.
            setError(std::string("skipped a sentence: ") + ex.what());
        }
    }
    if (waves.empty()) { setError("nothing in the text could be read"); return nullptr; }

    std::vector<float> wave;
    for (auto& w : waves) wave.insert(wave.end(), w.begin(), w.end());
    float loudest = 0;
    for (float v : wave) loudest = std::max(loudest, std::fabs(v));
    if (loudest > PEAK) for (float& v : wave) v *= PEAK / loudest;

    jfloatArray out = env->NewFloatArray(jsize(wave.size()));
    if (out) env->SetFloatArrayRegion(out, 0, jsize(wave.size()), wave.data());
    return out;
}

}  // extern "C"
