// eSpeak NG, loaded at run time (espeak-ng.dll / libespeak-ng.so; GPL-3, not linked into this program), called the way the
// Python front end calls it through phonemizer 3.6 (EspeakBackend(voice, preserve_punctuation=False, with_stress=True),
// Separator(phone=" ", word=" _ ")): one word per call, IPA with "_" between phones, stress marks kept.
#pragma once
#include <map>
#include <mutex>
#include <string>
#include <vector>

class Espeak {
public:
    // library: path of the shared library; data: the espeak-ng-data directory. Empty = next to the executable, then
    // the ESPEAK_NG_LIBRARY / ESPEAK_NG_DATA environment variables.
    Espeak(const std::string& library, const std::string& data);
    ~Espeak();
    // Raw phone tokens of one word for a voice code ("ta", "en-us", ...): text_m22.espeak_raw.
    std::vector<std::string> raw(const std::string& word, const std::string& voice_code);
    std::string version() const { return version_; }

private:
    void* lib_ = nullptr;
    std::string version_, current_voice_;
    std::map<std::string, std::string> identifiers_;            // language code -> voice identifier
    std::map<std::pair<std::string, std::string>, std::vector<std::string>> cache_;
    std::mutex mutex_;
    using InitializeFn = int (*)(int, int, const char*, int);
    using SetVoiceByNameFn = int (*)(const char*);
    using TextToPhonemesFn = const char* (*)(const void**, int, int);
    using InfoFn = const char* (*)(const char**);
    SetVoiceByNameFn set_voice_ = nullptr;
    TextToPhonemesFn text_to_phonemes_ = nullptr;
    void select(const std::string& voice_code);
};
