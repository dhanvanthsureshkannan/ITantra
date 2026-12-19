// Multilingual front end (m22) in C++: text -> phoneme ids + nasal flags + a language id per token. A port of
// tinyvoca/tts_hi/tiny_voca/text_m22.py (with the Hindi rules of text.py and Epitran's Marathi rules) and of the sentence
// helpers of tiny_voca/infer.py. Tables: src/m22_tables.inc (scripts/m22_cpp_tables.py). Checked token for token against
// the Python front end and the training annotations by scripts/m22_cpp_frontend_check.py.
#pragma once
#include <cstdint>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

class Espeak;

struct M22Phonemized {
    std::vector<std::string> symbols;     // IPA phones, punctuation, <bos> <eos> <sp> <unk>
    std::vector<int32_t> ids;             // indices into the model's symbol table
    std::vector<int32_t> stress;          // 1 = nasalized vowel
    std::vector<int32_t> langs;           // language id per token (indices into the model's language list)
    std::vector<std::string> unknown;     // characters / phones without a mapping
};

class M22NothingToPronounce : public std::runtime_error {
public:
    using std::runtime_error::runtime_error;
};

class M22Frontend {
public:
    // espeak may be shared; it must outlive the front end. Throws when the model's symbols or languages are not the ones
    // this front end was generated for.
    M22Frontend(Espeak* espeak, const std::vector<std::string>& model_symbols, const std::vector<std::string>& model_languages);
    // = text_m22.phonemize(tag(text, lang)). With lang empty = text_m22.phonemize(text): a leading "⟦xx⟧" sets the
    // language, else Hindi.
    M22Phonemized phonemize(const std::string& text, const std::string& lang) const;   // throws M22NothingToPronounce
    static const char* fingerprint();
    static const std::vector<std::string>& symbols();     // the symbol table this front end was generated for
    static const std::vector<std::string>& languages();   // its language list (a token's language id indexes this)
    static bool has_language(const std::string& lang);
private:
    Espeak* espeak_;
};

// tiny_voca.infer helpers (sentence split, final mark, cutting a piece that is too long)
std::vector<std::string> m22_sentences(const std::string& text);
std::string m22_finished(const std::string& text);
std::vector<std::string> m22_shorter(const std::string& text);
