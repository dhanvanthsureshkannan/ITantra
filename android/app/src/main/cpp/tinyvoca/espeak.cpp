#ifdef _MSC_VER
#define _CRT_SECURE_NO_WARNINGS        // std::getenv
#endif
#include "espeak.h"

#include <cstdlib>
#include <stdexcept>
#include <sys/stat.h>

#ifdef _WIN32
#define NOMINMAX
#include <windows.h>
#else
#include <dlfcn.h>
#include <unistd.h>
#endif

#include "unicode.h"

namespace {
struct EspeakVoice {                    // espeak_VOICE (speak_lib.h)
    const char* name;
    const char* languages;              // priority byte, language, NUL, ... , NUL
    const char* identifier;
    unsigned char gender, age, variant, xx1;
    int score;
    void* spare;
};
using ListVoicesFn = const EspeakVoice** (*)(EspeakVoice*);

std::string exe_dir() {
#ifdef _WIN32
    wchar_t buf[MAX_PATH];
    const DWORD n = GetModuleFileNameW(nullptr, buf, MAX_PATH);
    std::wstring w(buf, n);
    w = w.substr(0, w.find_last_of(L"\\/"));
    const int len = WideCharToMultiByte(CP_UTF8, 0, w.c_str(), int(w.size()), nullptr, 0, nullptr, nullptr);
    std::string s(len, '\0');
    WideCharToMultiByte(CP_UTF8, 0, w.c_str(), int(w.size()), s.data(), len, nullptr, nullptr);
    return s;
#else
    char buf[4096];
    const ssize_t n = readlink("/proc/self/exe", buf, sizeof(buf) - 1);
    std::string s(buf, n > 0 ? size_t(n) : 0);
    return s.substr(0, s.find_last_of('/'));
#endif
}

bool exists(const std::string& p) {
    struct stat st;
    return stat(p.c_str(), &st) == 0;
}

void* open_library(const std::string& path) {
#ifdef _WIN32
    const int len = MultiByteToWideChar(CP_UTF8, 0, path.c_str(), -1, nullptr, 0);
    std::wstring w(len, L'\0');
    MultiByteToWideChar(CP_UTF8, 0, path.c_str(), -1, w.data(), len);
    return reinterpret_cast<void*>(LoadLibraryW(w.c_str()));
#else
    return dlopen(path.c_str(), RTLD_NOW | RTLD_LOCAL);
#endif
}

void* symbol(void* lib, const char* name) {
#ifdef _WIN32
    return reinterpret_cast<void*>(GetProcAddress(reinterpret_cast<HMODULE>(lib), name));
#else
    return dlsym(lib, name);
#endif
}

const char* env(const char* k) { const char* v = std::getenv(k); return v && *v ? v : nullptr; }
}  // namespace

Espeak::Espeak(const std::string& library_in, const std::string& data_in) {
#ifdef _WIN32
    const char* LIBNAME = "espeak-ng.dll";
#elif defined(__APPLE__)
    const char* LIBNAME = "libespeak-ng.dylib";
#else
    const char* LIBNAME = "libespeak-ng.so";
#endif
    std::string library = library_in, data = data_in;
    const std::string here = exe_dir();
    if (library.empty()) library = exists(here + "/" + LIBNAME) ? here + "/" + LIBNAME : (env("ESPEAK_NG_LIBRARY") ? env("ESPEAK_NG_LIBRARY") : LIBNAME);
    if (data.empty()) data = exists(here + "/espeak-ng-data") ? here + "/espeak-ng-data" : (env("ESPEAK_NG_DATA") ? env("ESPEAK_NG_DATA") : "");
    lib_ = open_library(library);
    if (!lib_) throw std::runtime_error("cannot load eSpeak NG (" + library + "): put " + std::string(LIBNAME) + " and espeak-ng-data next to the program (pip install espeakng-loader==0.2.4, then run the build script again)");
    auto init = reinterpret_cast<InitializeFn>(symbol(lib_, "espeak_Initialize"));
    auto list = reinterpret_cast<ListVoicesFn>(symbol(lib_, "espeak_ListVoices"));
    auto info = reinterpret_cast<InfoFn>(symbol(lib_, "espeak_Info"));
    set_voice_ = reinterpret_cast<SetVoiceByNameFn>(symbol(lib_, "espeak_SetVoiceByName"));
    text_to_phonemes_ = reinterpret_cast<TextToPhonemesFn>(symbol(lib_, "espeak_TextToPhonemes"));
    if (!init || !list || !set_voice_ || !text_to_phonemes_) throw std::runtime_error("eSpeak NG library lacks the expected functions");
    // phonemizer: espeak_Initialize(AUDIO_OUTPUT_SYNCHRONOUS, 0, data_path, 0) with the espeak-ng-data directory itself
    if (init(0x02, 0, data.empty() ? nullptr : data.c_str(), 0) <= 0) throw std::runtime_error("eSpeak NG failed to initialize (data: " + data + ")");
    if (info) { const char* p = nullptr; version_ = info(&p); }
    // phonemizer's set_voice: the first voice listed for a language code, skipping mbrola voices
    const EspeakVoice** voices = list(nullptr);
    for (int i = 0; voices && voices[i]; ++i) {
        std::string id = voices[i]->identifier ? voices[i]->identifier : "";
        std::string idn = id;
        for (char& ch : idn) if (ch == '\\') ch = '/';
        if (idn.rfind("mb/", 0) == 0) continue;
        const std::string language = voices[i]->languages ? std::string(voices[i]->languages + 1) : "";
        if (language.rfind("mbrola", 0) == 0) continue;
        if (!identifiers_.count(language)) identifiers_[language] = id;
    }
}

Espeak::~Espeak() {
#ifdef _WIN32
    if (lib_) FreeLibrary(reinterpret_cast<HMODULE>(lib_));
#else
    if (lib_) dlclose(lib_);
#endif
}

void Espeak::select(const std::string& voice_code) {
    if (voice_code == current_voice_) return;
    const auto it = identifiers_.find(voice_code);
    if (it == identifiers_.end()) throw std::runtime_error("eSpeak NG has no voice for \"" + voice_code + "\"");
    if (set_voice_(it->second.c_str()) != 0) throw std::runtime_error("eSpeak NG failed to load voice \"" + voice_code + "\"");
    current_voice_ = voice_code;
}

std::vector<std::string> Espeak::raw(const std::string& word_in, const std::string& voice_code) {
    std::lock_guard<std::mutex> lock(mutex_);
    const auto key = std::make_pair(voice_code, word_in);
    if (const auto it = cache_.find(key); it != cache_.end()) return it->second;
    // phonemizer Punctuation.remove (preserve_punctuation=False): runs of the marks ;:,.!?¡¿—…"«»“”(){}[] (, and . only
    // when not between two ASCII digits) and the whitespace around them -> one space; then strip
    const uni::U MARKS = U";:!?¡¿—…\"«»“”(){}[]";
    const uni::U w = uni::decode(word_in);
    auto digit = [](char32_t c) { return c >= '0' && c <= '9'; };
    auto mark_at = [&](size_t i) {
        const char32_t c = w[i];
        if (MARKS.find(c) != uni::U::npos) return true;
        if (c == ',' || c == '.') return !(i > 0 && digit(w[i - 1])) || !(i + 1 < w.size() && digit(w[i + 1]));
        return false;
    };
    uni::U cleaned;
    for (size_t i = 0; i < w.size();) {
        if (mark_at(i) || (uni::is_space(w[i]))) {
            size_t j = i; bool any_mark = false;
            while (j < w.size() && (mark_at(j) || uni::is_space(w[j]))) { any_mark |= mark_at(j); ++j; }
            if (any_mark) { cleaned.push_back(' '); i = j; continue; }
            cleaned.append(w, i, j - i); i = j; continue;
        }
        cleaned.push_back(w[i]); ++i;
    }
    size_t a = 0, b = cleaned.size();
    while (a < b && uni::is_space(cleaned[a])) ++a;
    while (b > a && uni::is_space(cleaned[b - 1])) --b;
    const std::string text = uni::encode(cleaned.substr(a, b - a));

    select(voice_code);
    // EspeakWrapper.text_to_phonemes: clause by clause, phonemes_mode = '_' << 8 | IPA, joined with " "
    std::string joined;
    const char* ptr = text.c_str();
    const void* tp = ptr;
    bool first = true;
    while (tp != nullptr) {
        const char* ph = text_to_phonemes_(&tp, 1, ('_' << 8) | 0x02);
        if (ph && *ph) { if (!first) joined += ' '; joined += ph; first = false; }
    }
    // _postprocess_line + text_m22.espeak_raw: tokens = pieces between whitespace and "_"
    std::vector<std::string> tokens;
    const uni::U u = uni::decode(joined);
    uni::U cur;
    for (char32_t c : u) {
        if (c == '_' || uni::is_space(c)) { if (!cur.empty()) { tokens.push_back(uni::encode(cur)); cur.clear(); } }
        else cur.push_back(c);
    }
    if (!cur.empty()) tokens.push_back(uni::encode(cur));
    cache_[key] = tokens;
    return tokens;
}
