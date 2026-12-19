// Unicode helpers with Python's semantics (tables generated from Python's unicodedata by scripts/m22_cpp_tables.py):
// UTF-8 <-> UTF-32, NFC / NFD, str.isspace / isalnum / isalpha, re \w, category Cf.
#pragma once
#include <string>

namespace uni {
using U = std::u32string;

U decode(const std::string& s);              // invalid bytes -> U+FFFD
std::string encode(const U& u);
U nfd(const U& s);
U nfc(const U& s);
inline std::string nfd(const std::string& s) { return encode(nfd(decode(s))); }
inline std::string nfc(const std::string& s) { return encode(nfc(decode(s))); }

bool is_space(char32_t c);                   // str.isspace (= re \s for str patterns)
bool is_alnum(char32_t c);                   // str.isalnum
bool is_alpha(char32_t c);                   // str.isalpha
bool is_word(char32_t c);                    // re \w: isalnum or '_'
bool is_cf(char32_t c);                      // unicodedata.category(c) == "Cf"
}  // namespace uni
