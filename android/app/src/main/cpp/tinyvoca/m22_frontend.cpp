#include "m22_frontend.h"

#include <algorithm>
#include <map>
#include <regex>
#include <set>
#include <unordered_map>
#include <unordered_set>

#include "espeak.h"
#include "m22_tables.inc"
#include "unicode.h"

using uni::U;

namespace {
// "None" in a Python table is "" here; NONE_PHONE carries a phone-map None through the Hindi-rule path, where Python
// keeps the None until phonemize() turns it into <unk>.
const std::string NONE_PHONE = "\x01";

using Map = std::unordered_map<std::string, std::string>;
Map to_map(const std::vector<std::pair<std::string, std::string>>& v) { return Map(v.begin(), v.end()); }
std::vector<std::string> split_space(const std::string& s) {           // "a b" -> {"a", "b"} (phones have no spaces)
    std::vector<std::string> out; std::string cur;
    for (char ch : s) { if (ch == ' ') { if (!cur.empty()) out.push_back(cur); cur.clear(); } else cur += ch; }
    if (!cur.empty()) out.push_back(cur);
    return out;
}
std::string u8(char32_t c) { return uni::encode(U(1, c)); }

struct Tables {
    Map backend, espeak, script_of, script_default, punct_map, phone_map, indic_canon, indic_split, english_canon, english_split,
        epi_pass, consonant, nukta, indep, signs, homorganic, mm_c, mm_final, mm_sign, mm_indep, dev_vowel, ol, epi_map;
    std::unordered_map<std::string, Map> lang_fix;
    std::unordered_map<std::string, std::unordered_set<std::string>> english_words;
    std::unordered_set<std::string> phone_set, punctuation, short_vowels, vowel_set, epi_segs;
    std::unordered_map<std::string, int> symbol_id, lang_id;
    std::unordered_set<char32_t> strip, digits;
    std::vector<std::pair<std::wregex, std::wstring>> epi_post;
    size_t epi_map_longest = 0, epi_seg_longest = 0;
    Tables() {
        backend = to_map(BACKEND); espeak = to_map(ESPEAK); script_of = to_map(SCRIPT_OF); script_default = to_map(SCRIPT_DEFAULT_LANG);
        punct_map = to_map(PUNCT_MAP); phone_map = to_map(PHONE_MAP); indic_canon = to_map(INDIC_CANON); indic_split = to_map(INDIC_SPLIT);
        english_canon = to_map(ENGLISH_CANON); english_split = to_map(ENGLISH_SPLIT); epi_pass = to_map(EPITRAN_PASSTHROUGH);
        consonant = to_map(CONSONANT_CHARS); nukta = to_map(NUKTA_FORMS); indep = to_map(INDEPENDENT_VOWELS); signs = to_map(VOWEL_SIGNS);
        homorganic = to_map(HOMORGANIC); mm_c = to_map(MM_C); mm_final = to_map(MM_FINAL); mm_sign = to_map(MM_SIGN);
        mm_indep = to_map(MM_INDEP); dev_vowel = to_map(DEV_VOWEL); ol = to_map(OL); epi_map = to_map(EPI_MAP);
        for (const auto& [lang, m] : LANG_FIX) lang_fix[lang] = to_map(m);
        for (const auto& [lang, ws] : ENGLISH_WORDS) english_words[lang] = std::unordered_set<std::string>(ws.begin(), ws.end());
        phone_set.insert(PHONES.begin(), PHONES.end());
        punctuation.insert(PUNCTUATION.begin(), PUNCTUATION.end());
        short_vowels.insert(SHORT_VOWELS.begin(), SHORT_VOWELS.end());
        vowel_set.insert(VOWELS.begin(), VOWELS.end());
        for (size_t i = 0; i < SYMBOLS.size(); ++i) symbol_id[SYMBOLS[i]] = int(i);
        for (size_t i = 0; i < LANGS.size(); ++i) lang_id[LANGS[i]] = int(i);
        for (const auto& s : STRIP_CHARS) strip.insert(uni::decode(s)[0]);
        for (const auto& s : DIGIT_CHARS) digits.insert(uni::decode(s)[0]);
        for (const auto& [k, v] : EPI_MAP) epi_map_longest = std::max(epi_map_longest, uni::decode(k).size());
        for (const auto& s : EPI_SEGS) { epi_segs.insert(s); epi_seg_longest = std::max(epi_seg_longest, uni::decode(s).size()); }
        auto wide = [](const std::string& s) {                         // rule patterns are BMP only (generator)
            std::wstring w;
            for (char32_t c : uni::decode(s)) {
                if (c > 0xFFFF) throw std::logic_error("Epitran rule outside the BMP");
                w.push_back(wchar_t(c));
            }
            return w;
        };
        for (const auto& [pat, rep] : EPI_POST) epi_post.emplace_back(std::wregex(wide(pat), std::regex::ECMAScript), L"$1" + wide(rep) + L"$3");
    }
};
const Tables& T() { static const Tables t; return t; }

const std::string* find(const Map& m, const std::string& k) { const auto it = m.find(k); return it == m.end() ? nullptr : &it->second; }
std::string get(const Map& m, const std::string& k) { const auto* v = find(m, k); return v ? *v : k; }   // dict.get(k, k)

using Phones = std::vector<std::pair<std::string, int>>;              // (phone, nasal)

// ------------------------------------------------------------------ text
U normalize_text(const U& in) {
    const auto& t = T();
    U text = uni::nfc(in), s;
    for (char32_t c : text) if (!t.strip.count(c)) s.push_back(c);
    text.clear();
    for (char32_t c : s) {                                              // .replace("ॐ", "ओम्").replace("ॲ", "ऍ").replace("ऩ", "न")
        if (c == U'ॐ') text += U"ओम्";
        else if (c == U'ॲ') text.push_back(U'ऍ');
        else if (c == U'ऩ') text.push_back(U'न');
        else text.push_back(c);
    }
    // NOISE: <[^>]{0,40}> | \[[^\]]{0,40}\]  -> " "
    s.clear();
    for (size_t i = 0; i < text.size();) {
        const char32_t open = text[i];
        if (open == '<' || open == '[') {
            const char32_t close = open == '<' ? '>' : ']';
            size_t j = i + 1;
            while (j < text.size() && text[j] != close && j - i - 1 < 41) ++j;
            if (j < text.size() && text[j] == close && j - i - 1 <= 40) { s.push_back(' '); i = j + 1; continue; }
        }
        s.push_back(text[i]); ++i;
    }
    text.clear();
    for (char32_t c : s) if (!uni::is_cf(c)) text.push_back(c);
    s.clear();
    for (char32_t c : text) {
        const std::string k = u8(c);
        if (const auto* v = find(t.punct_map, k)) s += v->empty() ? U(1, ' ') : uni::decode(*v);
        else s.push_back(c);
    }
    // (?<=\w)['’](?=\w) -> "" (lookarounds see the original string)
    text.clear();
    for (size_t i = 0; i < s.size(); ++i) {
        if ((s[i] == '\'' || s[i] == 0x2019) && i > 0 && uni::is_word(s[i - 1]) && i + 1 < s.size() && uni::is_word(s[i + 1])) continue;
        text.push_back(s[i]);
    }
    // \.{3,} -> …
    s.clear();
    for (size_t i = 0; i < text.size();) {
        if (text[i] == '.') {
            size_t j = i; while (j < text.size() && text[j] == '.') ++j;
            if (j - i >= 3) s.push_back(0x2026); else s.append(text, i, j - i);
            i = j; continue;
        }
        s.push_back(text[i]); ++i;
    }
    // \s+ -> " ", strip
    text.clear();
    bool sp = false;
    for (char32_t c : s) {
        if (uni::is_space(c)) { sp = true; continue; }
        if (sp && !text.empty()) text.push_back(' ');
        sp = false; text.push_back(c);
    }
    return text;
}

struct Chunk { bool punct; U token; };
std::vector<Chunk> chunks(const U& text) {
    const auto& t = T();
    auto is_p = [&](char32_t c) { return t.punctuation.count(u8(c)) > 0; };
    std::vector<Chunk> out;
    for (size_t i = 0; i < text.size();) {
        if (uni::is_space(text[i])) { ++i; continue; }
        if (is_p(text[i])) { out.push_back({true, U(1, text[i])}); ++i; continue; }
        size_t j = i;
        while (j < text.size() && !uni::is_space(text[j]) && !is_p(text[j])) ++j;
        out.push_back({false, text.substr(i, j - i)});
        i = j;
    }
    return out;
}

const char* script_of_char(char32_t c) {
    if (c < 0x80 && uni::is_alpha(c)) return "latn";
    for (const auto& r : RANGES) if (c >= r.lo && c <= r.hi) return r.name;
    return nullptr;
}

std::string word_script(const U& w) {                                 // most frequent script, first seen wins ties
    std::vector<std::pair<std::string, int>> counts;
    for (char32_t c : w) {
        const char* s = script_of_char(c);
        if (!s) continue;
        auto it = std::find_if(counts.begin(), counts.end(), [&](auto& p) { return p.first == s; });
        if (it == counts.end()) counts.emplace_back(s, 1); else ++it->second;
    }
    if (counts.empty()) return "";
    auto best = counts.begin();
    for (auto it = counts.begin(); it != counts.end(); ++it) if (it->second > best->second) best = it;
    return best->first;
}

bool has_digit(const U& w) {
    const auto& t = T();
    return std::any_of(w.begin(), w.end(), [&](char32_t c) { return t.digits.count(c) > 0; });
}

// ------------------------------------------------------------------ eSpeak symbols -> ours (text_m22.canon_espeak)
bool ends_with(const U& s, const U& suffix) { return s.size() >= suffix.size() && s.compare(s.size() - suffix.size(), suffix.size(), suffix) == 0; }

Phones canon_espeak(const std::vector<std::string>& tokens, bool english) {
    const auto& t = T();
    static const U VOWEL_LETTERS = U"aeiouəɛɔɪʊæɐɨʉɯ";
    Phones out;
    for (const std::string& tok_in : tokens) {
        U tok = uni::nfc(uni::decode(tok_in));
        // LANG_SWITCH ^[(][a-z-]+[)]$
        if (tok.size() >= 3 && tok.front() == '(' && tok.back() == ')' &&
            std::all_of(tok.begin() + 1, tok.end() - 1, [](char32_t c) { return (c >= 'a' && c <= 'z') || c == '-'; }))
            continue;
        U clean;
        for (char32_t c : tok) if (c != U'ˈ' && c != U'ˌ' && c != U'ʲ' && c != U'+' && c != U'ʼ') clean.push_back(c);
        tok = clean;
        if (tok.empty()) continue;
        if (std::any_of(tok.begin(), tok.end(), [&](char32_t c) { return (c >= '0' && c <= '9') || t.digits.count(c); }))
            throw std::runtime_error("eSpeak left digits unread");
        const size_t half = tok.size() / 2;
        if (tok.size() > 1 && tok.size() % 2 == 0 && tok.compare(0, half, tok, half, half) == 0) {     // a geminate in one token
            const std::string h = uni::encode(tok.substr(0, half));
            const Phones p = canon_espeak({h, h}, english);
            out.insert(out.end(), p.begin(), p.end());
            continue;
        }
        int nasal = 0;
        {
            U d = uni::nfd(tok);
            if (d.find(0x0303) != U::npos) {
                nasal = 1;
                d.erase(std::remove(d.begin(), d.end(), char32_t(0x0303)), d.end());
                tok = uni::nfc(d);
            }
        }
        std::string ts = uni::encode(tok);
        Phones extra;
        if (!english && ends_with(tok, U"ʰχ") && !find(t.indic_split, ts)) {   // visarga after a vowel: vowel + h
            tok = tok.substr(0, tok.size() - 2); ts = uni::encode(tok);
            extra.emplace_back("ɦ", 0);
        }
        if (!english) {
            if (const auto* parts = find(t.indic_split, ts)) {
                const auto ps = split_space(*parts);
                for (size_t k = 0; k < ps.size(); ++k) out.emplace_back(get(t.phone_map, ps[k]), k == 0 ? nasal : 0);
                out.insert(out.end(), extra.begin(), extra.end());
                continue;
            }
        }
        if (english) {
            if (const auto* parts = find(t.english_split, ts)) {
                for (const auto& p : split_space(*parts)) out.emplace_back(p, 0);
                continue;
            }
            if (const auto* v = find(t.english_canon, ts)) {
                if (v->empty()) continue;                                // None: dropped
                ts = *v;
            }
        } else {
            ts = get(t.indic_canon, ts);
        }
        tok = uni::decode(ts);
        bool geminate = false;
        if (ends_with(tok, U"ː") && tok.size() > 1) {
            U body = tok.substr(0, tok.size() - 1);
            while (!body.empty() && (body.back() == U'ʰ' || body.back() == U'ʱ')) body.pop_back();
            geminate = VOWEL_LETTERS.find(body) == U::npos;              // Python: `body not in "aeiou..."` (substring test)
        }
        if (geminate) {
            const std::string b0 = uni::encode(tok.substr(0, tok.size() - 1));
            const std::string base = english ? b0 : get(t.indic_canon, b0);
            out.emplace_back(base, 0); out.emplace_back(base, 0);
            continue;
        }
        out.emplace_back(ts, nasal);
        out.insert(out.end(), extra.begin(), extra.end());
    }
    Phones mapped;
    for (auto& [p, n] : out) {
        const std::string m = p.empty() ? std::string() : get(t.phone_map, p);
        if (!m.empty()) mapped.emplace_back(m, n);                       // map value None = drop
    }
    return mapped;
}

// ------------------------------------------------------------------ Epitran mar-Deva (simple.py + rules.py + panphon segs_safe)
std::vector<std::string> epitran_trans_list(const U& word) {
    const auto& t = T();
    U text;
    for (char32_t c : word) text.push_back(c < 0x80 && c >= 'A' && c <= 'Z' ? c + 32 : c);   // lower()
    text = uni::nfd(text);
    U tr;
    for (size_t i = 0; i < text.size();) {                             // greedy longest grapheme
        bool hit = false;
        for (size_t L = std::min(t.epi_map_longest, text.size() - i); L >= 1; --L) {
            if (const auto* v = find(t.epi_map, uni::encode(text.substr(i, L)))) { tr += uni::decode(*v); i += L; hit = true; break; }
        }
        if (!hit) { tr.push_back(text[i]); ++i; }
    }
    // wchar_t is 16-bit on Windows: characters above U+FFFF go through the rules as private-use stand-ins (the rules
    // never match those) and come back afterwards
    U astral;
    std::wstring w;
    for (char32_t c : tr) {
        if (c > 0xFFFF) { w.push_back(wchar_t(0xE000 + astral.size() % 0x1000)); astral.push_back(c); }
        else w.push_back(wchar_t(c));
    }
    for (const auto& [re, fmt] : t.epi_post) w = std::regex_replace(w, re, fmt);
    U post;
    size_t next_astral = 0;
    for (wchar_t c : w) {
        const char32_t cp = char32_t(c);
        if (!astral.empty() && cp >= 0xE000 && cp < 0xF000 && next_astral < astral.size() && cp == 0xE000 + next_astral % 0x1000)
            post.push_back(astral[next_astral++]);
        else post.push_back(cp);
    }
    U s = uni::nfd(uni::nfc(post));
    std::vector<std::string> segs;
    for (size_t i = 0; i < s.size();) {                                // panphon longest one-segment prefix, else one character
        size_t found = 0;
        for (size_t L = std::min(t.epi_seg_longest, s.size() - i); L >= 1; --L)
            if (t.epi_segs.count(uni::encode(s.substr(i, L)))) { found = L; break; }
        const size_t L = found ? found : 1;
        segs.push_back(uni::encode(s.substr(i, L)));
        i += L;
    }
    return segs;
}

Phones epitran_phones(const U& word) {
    const auto& t = T();
    std::vector<std::string> out;
    for (const std::string& seg_in : epitran_trans_list(word)) {
        if (const auto* vowel = find(t.epi_pass, seg_in)) {             // Devanagari signs Epitran leaves untouched
            if (!vowel->empty() && !out.empty() && out.back() == "ə") out.back() = *vowel;
            else if (!vowel->empty()) out.push_back(*vowel);
            continue;
        }
        U seg = uni::decode(seg_in);
        if (std::all_of(seg.begin(), seg.end(), uni::is_space) || seg_in == "ː") continue;
        seg = uni::nfd(seg);
        seg.erase(std::remove(seg.begin(), seg.end(), char32_t(0x0361)), seg.end());
        const bool breathy = seg.find(0x0324) != U::npos;
        seg.erase(std::remove(seg.begin(), seg.end(), char32_t(0x0324)), seg.end());
        seg = uni::nfc(seg);
        auto replace_all = [&](const U& a, const U& b) {
            for (size_t p = seg.find(a); p != U::npos; p = seg.find(a, p + b.size())) seg.replace(p, a.size(), b);
        };
        replace_all(U"dʑ", U"dʒ"); replace_all(U"tɕ", U"tʃ");
        static const std::map<U, U> FIX = {{U"ts", U"tʃ"}, {U"dz", U"dʒ"}, {U"tsʰ", U"tʃʰ"}, {U"r", U"ɾ"},
                                           {U"æː", U"æ"}, {U"ɽ̥", U"ɽ"}};
        if (const auto it = FIX.find(seg); it != FIX.end()) seg = it->second;
        if (breathy) seg.push_back(0x02B1);
        out.push_back(uni::encode(seg));
    }
    return canon_espeak(out, false);
}

// ------------------------------------------------------------------ Hindi rules (text.py _aksharas / _word_phones / _resolve)
struct Unit {
    bool c = false;                       // consonant unit, else independent vowel
    std::string phone;                    // C: the consonant
    std::vector<std::string> vowel;       // C: vowel sign phones, V: the vowel; empty = None
    int nasal = 0;
    bool virama = false;
};

std::vector<Unit> aksharas(const U& w, std::vector<std::string>& unknown) {
    const auto& t = T();
    const char32_t VIRAMA = U'्', NUKTA = U'़', ANUSVARA = U'ं', CHANDRABINDU = U'ँ', VISARGA = U'ः', AVAGRAHA = U'ऽ';
    auto vow = [](const std::string& v) { return split_space(v); };
    std::vector<Unit> units;
    const size_t n = w.size();
    for (size_t i = 0; i < n;) {
        const std::string ch = u8(w[i]);
        if (const auto* cons = find(t.consonant, ch)) {
            std::string phone = *cons;
            size_t j = i + 1;
            if (j < n && w[j] == NUKTA) { if (const auto* v = find(t.nukta, ch)) phone = *v; ++j; }   // NUKTA_FORMS.get(c, phone)
            std::vector<std::string> vowel; bool virama = false;
            if (j < n && w[j] == VIRAMA) { virama = true; ++j; }
            else if (j < n && find(t.signs, u8(w[j]))) { vowel = vow(*find(t.signs, u8(w[j]))); ++j; }
            int nasal = 0;
            while (j < n && (w[j] == ANUSVARA || w[j] == CHANDRABINDU || w[j] == VISARGA)) {
                if (w[j] == VISARGA) {
                    units.push_back({true, phone, vowel, nasal, virama});
                    phone = "ɦ"; vowel.clear(); virama = true; nasal = 0;
                } else {
                    nasal = std::max(nasal, w[j] == CHANDRABINDU ? 2 : 1);
                }
                ++j;
            }
            units.push_back({true, phone, vowel, nasal, virama});
            i = j;
        } else if (const auto* v = find(t.indep, ch)) {
            std::vector<std::string> vowel = vow(*v);
            bool has = true;                                            // Python: vowel is not None
            size_t j = i + 1; int nasal = 0;
            while (j < n && (w[j] == ANUSVARA || w[j] == CHANDRABINDU || w[j] == VISARGA)) {
                if (w[j] == VISARGA) {
                    // Python appends ("V", vowel, nasal) even when vowel is already None (a second visarga): that unit
                    // becomes a None phone -> <unk>
                    units.push_back({false, "", has ? vowel : std::vector<std::string>{NONE_PHONE}, nasal, false});
                    has = false; nasal = 0;
                    units.push_back({true, "ɦ", {}, 0, true});
                } else {
                    nasal = std::max(nasal, w[j] == CHANDRABINDU ? 2 : 1);
                }
                ++j;
            }
            if (has) units.push_back({false, "", vowel, nasal, false});
            i = j;
        } else if (w[i] == AVAGRAHA) {
            ++i;
        } else if (find(t.signs, ch) || w[i] == ANUSVARA || w[i] == CHANDRABINDU || w[i] == NUKTA || w[i] == VIRAMA || w[i] == VISARGA) {
            if (const auto* s = find(t.signs, ch)) {
                units.push_back({false, "", vow(*s), 0, false});
            } else if ((w[i] == ANUSVARA || w[i] == CHANDRABINDU) && !units.empty()) {
                units.back().nasal = w[i] == CHANDRABINDU ? 2 : 1;
            }
            ++i;
        } else {
            unknown.push_back(ch);
            ++i;
        }
    }
    return units;
}

Phones resolve(const std::vector<Unit>& units, const std::vector<char>& keep) {
    const auto& t = T();
    std::vector<std::pair<std::string, int>> phones;
    for (size_t k = 0; k < units.size(); ++k) {
        const Unit& u = units[k];
        if (!u.c) {
            for (const auto& p : u.vowel) phones.emplace_back(p, 0);
            phones.back().second = u.nasal;
            continue;
        }
        phones.emplace_back(u.phone, 0);
        if (!u.vowel.empty()) for (const auto& p : u.vowel) phones.emplace_back(p, 0);
        else if (keep[k]) phones.emplace_back("ə", 0);
        if (u.nasal) phones.back().second = u.nasal;
    }
    Phones out;
    for (size_t idx = 0; idx < phones.size(); ++idx) {
        const auto& [p, nasal] = phones[idx];
        const std::string* nxt_h = idx + 1 < phones.size() ? find(t.homorganic, phones[idx + 1].first) : nullptr;
        if (nasal && t.vowel_set.count(p)) {
            if (nasal == 1 && t.short_vowels.count(p) && nxt_h) { out.emplace_back(p, 0); out.emplace_back(*nxt_h, 0); }
            else out.emplace_back(p, 1);
        } else if (nasal) {
            out.emplace_back(p, 0);
            if (nxt_h) out.emplace_back(*nxt_h, 0);
        } else {
            out.emplace_back(p, 0);
        }
    }
    Phones fixed;                                                       // ज्ञ is said /ɡj/
    for (size_t i = 0; i < out.size();) {
        if (i + 1 < out.size() && out[i].first == "dʒ" && out[i + 1].first == "ɲ") { fixed.emplace_back("ɡ", 0); fixed.emplace_back("j", 0); i += 2; }
        else { fixed.push_back(out[i]); ++i; }
    }
    return fixed;
}

Phones hindi_word_phones(const U& word, std::vector<std::string>& unknown, bool delete_schwa) {
    const std::vector<Unit> units = aksharas(word, unknown);
    if (units.empty()) return {};
    const int n = int(units.size());
    std::vector<char> schwa(n), keep;
    for (int k = 0; k < n; ++k) schwa[k] = units[k].c && units[k].vowel.empty() && !units[k].virama;
    keep = schwa;
    if (!delete_schwa) return resolve(units, keep);
    int syllables = 0, last_c = -1;
    for (int k = 0; k < n; ++k) {
        if (!units[k].c || !units[k].vowel.empty() || schwa[k]) ++syllables;
        if (units[k].c) last_c = k;
    }
    if (last_c == n - 1 && schwa[last_c] && syllables > 1 && !units[last_c].nasal) keep[last_c] = 0;
    auto has_vowel = [&](int k) { return !units[k].c || !units[k].vowel.empty() || keep[k]; };
    auto longest_cluster = [&]() {
        int run = 0, best = 0;
        for (int m = 0; m < n; ++m) { run = has_vowel(m) ? 0 : run + 1; best = std::max(best, run); }
        return best;
    };
    for (int k = n - 2; k > 0; --k) {
        if (!keep[k] || units[k].nasal) continue;
        if (!has_vowel(k - 1) || !units[k + 1].c || !has_vowel(k + 1)) continue;
        keep[k] = 0;
        if (longest_cluster() >= 3) keep[k] = 1;
    }
    return resolve(units, keep);
}

// ------------------------------------------------------------------ other scripts
U to_devanagari(const U& word_in) {
    static const std::set<char32_t> BRAHMIC = {0x0980, 0x0A00, 0x0A80, 0x0B00, 0x0B80, 0x0C00, 0x0C80, 0x0D00};
    U word;
    for (char32_t c : word_in) word.push_back(c == U'ৰ' ? U'র' : c == U'ৱ' ? U'ব' : c);
    U out;
    for (char32_t c : word) {
        const char32_t base = c & ~char32_t(0x7F);
        out.push_back(BRAHMIC.count(base) ? c - base + 0x0900 : c);
    }
    return out;
}

U meitei_to_devanagari(const U& word) {
    const auto& t = T();
    U out;
    for (char32_t c : word) {
        const std::string ch = u8(c);
        if (const auto* v = find(t.mm_c, ch)) out += uni::decode(*v);
        else if (const auto* v2 = find(t.mm_final, ch)) out += uni::decode(*v2);
        else if (const auto* s = find(t.mm_sign, ch)) {
            if (!out.empty() && out.back() == U'अ') { out.pop_back(); out += uni::decode(*find(t.dev_vowel, *s)); }
            else out += uni::decode(*s);
        } else if (const auto* v3 = find(t.mm_indep, ch)) out += uni::decode(*v3);
        else if (c == U'ꯪ') out.push_back(U'ं');
        else if (c == U'꯭') out.push_back(U'्');
        else if (c == U'꯬') continue;
        else out.push_back(c);
    }
    return out;
}

Phones olchiki_phones(const U& word, std::vector<std::string>& unknown) {
    const auto& t = T();
    std::vector<std::pair<std::string, int>> out;
    for (char32_t c : word) {
        const std::string ch = u8(c);
        if (c == U'ᱚ') out.emplace_back("ɔ", 0);
        else if (const auto* v = find(t.ol, ch)) out.emplace_back(*v, 0);
        else if (c == U'ᱷ' && !out.empty()) {
            std::string& prev = out.back().first;
            if (prev == "k" || prev == "t̪" || prev == "ʈ" || prev == "p" || prev == "tʃ") prev += "ʰ";
            else if (prev == "ɡ" || prev == "d̪" || prev == "ɖ" || prev == "b" || prev == "dʒ" || prev == "ɽ") prev += "ʱ";
            else out.emplace_back("ɦ", 0);
        } else if (c == U'ᱸ' && !out.empty()) out.back().second = 1;
        else if (U(U"ᱹᱺᱻᱼᱽ").find(c) != U::npos) continue;
        else unknown.push_back(ch);
    }
    Phones r;
    for (auto& [p, n] : out) { const auto* m = find(t.phone_map, p); r.emplace_back(m ? (m->empty() ? NONE_PHONE : *m) : p, n); }
    return r;
}

// text_m22.word_phones -> (phones, language of the word)
std::pair<Phones, std::string> word_phones(Espeak* espeak, const U& word, const std::string& lang, std::vector<std::string>& unknown) {
    const auto& t = T();
    std::string script = word_script(word);
    const std::string& lang_backend = t.backend.at(lang);
    if (script.empty() && has_digit(word)) {
        if (lang_backend.rfind("espeak:", 0) != 0)
            throw std::runtime_error("digits in a " + lang + " sentence (no number reader for this language): " + uni::encode(word));
        script = t.script_of.at(lang);
    }
    if (script.empty()) {
        for (char32_t c : word) unknown.push_back(u8(c));
        return {{}, lang};
    }
    const std::string* sl = find(t.script_of, lang);
    const std::string wlang = (sl && *sl == script) ? lang : t.script_default.at(script);
    const std::string& kind = t.backend.at(wlang);
    if (has_digit(word) && kind.rfind("espeak:", 0) != 0)
        throw std::runtime_error("digits in a " + wlang + " word (no number reader for this language): " + uni::encode(word));
    Phones phones;
    auto lang_fix = [&](Phones& ps) {
        const auto it = t.lang_fix.find(wlang);
        if (it == t.lang_fix.end()) return;
        for (auto& [p, n] : ps) p = get(it->second, p);
    };
    if (kind.rfind("espeak:", 0) == 0) {
        if (!espeak) throw std::runtime_error("this text needs eSpeak NG (" + wlang + ")");
        phones = canon_espeak(espeak->raw(uni::encode(word), kind.substr(7)), wlang == "en");
        lang_fix(phones);
    } else if (kind == "olchiki") {
        phones = olchiki_phones(word, unknown);
    } else if (kind.rfind("epitran:", 0) == 0) {
        if (kind != "epitran:mar-Deva") throw std::runtime_error("no C++ port of Epitran " + kind);
        phones = epitran_phones(word);
    } else {
        const U dev = wlang == "mni" ? meitei_to_devanagari(word) : (kind.find("offset") != std::string::npos ? to_devanagari(word) : word);
        const bool keep_all = kind.size() >= 4 && kind.compare(kind.size() - 4, 4, "keep") == 0;
        for (auto& [p, n] : hindi_word_phones(dev, unknown, !keep_all)) {
            const auto* m = find(t.phone_map, p);
            phones.emplace_back(m ? (m->empty() ? NONE_PHONE : *m) : p, n);
        }
        lang_fix(phones);
    }
    const auto ew = t.english_words.find(lang);
    const std::string out_lang = (ew != t.english_words.end() && ew->second.count(uni::encode(word))) ? "en" : wlang;
    return {phones, out_lang};
}

bool space_or_bom(char32_t c) { return uni::is_space(c) || c == 0xFEFF; }

bool ends_with_abbreviation(const U& t) {                             // infer._NOT_AN_END (ASCII, case-insensitive)
    if (t.empty() || t.back() != '.') return false;
    const U body = t.substr(0, t.size() - 1);
    auto word_ascii = [](char32_t c) { return c < 0x80 && ((c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '_'); };
    static const char* ABBR[] = {"mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "vs", "etc", "no", "inc", "ltd", "co",
                                 "e.g", "i.e", "a.m", "p.m"};
    for (const char* a : ABBR) {
        const size_t L = std::char_traits<char>::length(a);
        if (body.size() < L) continue;
        bool ok = true;
        for (size_t k = 0; k < L; ++k) {
            char32_t c = body[body.size() - L + k];
            if (c >= 'A' && c <= 'Z') c += 32;
            if (c != char32_t(a[k])) { ok = false; break; }
        }
        if (!ok) continue;
        const size_t start = body.size() - L;
        if (start == 0 || !word_ascii(body[start - 1])) return true;
    }
    if (!body.empty()) {
        const char32_t c = body.back();
        const bool letter = c < 0x80 && ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z'));
        if (letter && (body.size() == 1 || !word_ascii(body[body.size() - 2]))) return true;
    }
    return false;
}
}  // namespace

// ------------------------------------------------------------------ public
const char* M22Frontend::fingerprint() { return FINGERPRINT; }
const std::vector<std::string>& M22Frontend::symbols() { return SYMBOLS; }
const std::vector<std::string>& M22Frontend::languages() { return LANGS; }
bool M22Frontend::has_language(const std::string& lang) { return T().lang_id.count(lang) > 0; }

M22Frontend::M22Frontend(Espeak* espeak, const std::vector<std::string>& model_symbols, const std::vector<std::string>& model_languages)
    : espeak_(espeak) {
    if (model_symbols != SYMBOLS) throw std::runtime_error("the model's symbol table is not this front end's (m22)");
    if (model_languages != LANGS) throw std::runtime_error("the model's language list is not this front end's (m22)");
}

M22Phonemized M22Frontend::phonemize(const std::string& text_in, const std::string& lang_in) const {
    const auto& t = T();
    U text = uni::decode(text_in);
    std::string lang = lang_in.empty() ? "hi" : lang_in;                 // phonemize() without a tag reads Hindi
    {                                                                   // TAG ^\s*⟦([a-z]{2,3})⟧\s*
        size_t i = 0;
        while (i < text.size() && uni::is_space(text[i])) ++i;
        if (lang_in.empty() && i < text.size() && text[i] == U'⟦') {   // Python: phonemize(text) reads its own tag
            size_t j = i + 1;
            while (j < text.size() && text[j] >= 'a' && text[j] <= 'z') ++j;
            if (j < text.size() && text[j] == U'⟧' && j - i - 1 >= 2 && j - i - 1 <= 3) {
                lang = uni::encode(text.substr(i + 1, j - i - 1));
                size_t k = j + 1;
                while (k < text.size() && uni::is_space(text[k])) ++k;
                text = text.substr(k);
            }
        }
    }
    if (!t.lang_id.count(lang)) throw std::runtime_error("unknown language \"" + lang + "\"");
    // Python checks emptiness on the tagged text "⟦xx⟧ body", which is never empty; an empty body ends as <bos><eos>
    // and raises NothingToPronounce below.
    if (text_in.find_first_not_of(" \t\r\n\f\v") == std::string::npos && lang_in.empty())
        throw std::runtime_error("text must not be empty");
    const int sid = t.lang_id.at(lang);
    M22Phonemized r;
    auto push = [&](const std::string& s, int stress, int l) { r.symbols.push_back(s); r.stress.push_back(stress); r.langs.push_back(l); };
    push("<bos>", 0, sid);
    for (const Chunk& ch : chunks(normalize_text(text))) {
        const std::string tok = uni::encode(ch.token);
        if (ch.punct) {
            if (r.symbols.back() != tok) push(tok, 0, sid);
            continue;
        }
        auto [phones, wlang] = word_phones(espeak_, ch.token, lang, r.unknown);
        if (phones.empty()) continue;
        if (t.phone_set.count(r.symbols.back()) || r.symbols.back() == "<unk>") push("<sp>", 0, sid);
        for (auto& [p, n] : phones) {
            std::string ph = p;
            if (!t.phone_set.count(ph)) { r.unknown.push_back(ph == NONE_PHONE ? "None" : ph); ph = "<unk>"; }
            push(ph, n ? 1 : 0, t.lang_id.at(wlang));
        }
    }
    push("<eos>", 0, sid);
    if (!std::any_of(r.symbols.begin(), r.symbols.end(), [&](const std::string& s) { return t.phone_set.count(s) || s == "<unk>"; }))
        throw M22NothingToPronounce("the text has nothing to pronounce");
    for (const auto& s : r.symbols) r.ids.push_back(t.symbol_id.at(s));
    return r;
}

std::vector<std::string> m22_sentences(const std::string& text) {
    const U in = uni::decode(text);
    U t;                                                                // [\s﻿]+ -> " ", strip
    bool sp = false;
    for (char32_t c : in) {
        if (space_or_bom(c)) { sp = true; continue; }
        if (sp && !t.empty()) t.push_back(' ');
        sp = false; t.push_back(c);
    }
    // _SENTENCE_END: (?:(?<=[.!?…])|(?<=[.!?…]["')\]]))\s+(?=["'(\[]?[A-Z0-9ऀ-ॿ])   (whitespace is single spaces here)
    auto end_mark = [](char32_t c) { return c == '.' || c == '!' || c == '?' || c == 0x2026; };
    auto closing = [](char32_t c) { return c == '"' || c == '\'' || c == ')' || c == ']'; };
    auto opening = [](char32_t c) { return c == '"' || c == '\'' || c == '(' || c == '['; };
    auto starter = [](char32_t c) { return (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || (c >= 0x900 && c <= 0x97F); };
    std::vector<U> pieces;
    size_t start = 0;
    for (size_t i = 0; i < t.size(); ++i) {
        if (t[i] != ' ') continue;
        const bool before = (i >= 1 && end_mark(t[i - 1])) || (i >= 2 && closing(t[i - 1]) && end_mark(t[i - 2]));
        size_t k = i + 1;
        const bool after = (k < t.size() && starter(t[k])) || (k + 1 < t.size() && opening(t[k]) && starter(t[k + 1]));
        if (before && after) { pieces.push_back(t.substr(start, i - start)); start = i + 1; }
    }
    pieces.push_back(t.substr(start));
    std::vector<U> parts;
    U current;
    for (const U& p : pieces) {
        current = current.empty() ? p : current + U(1, ' ') + p;
        if (!ends_with_abbreviation(current)) { parts.push_back(current); current.clear(); }
    }
    if (!current.empty()) parts.push_back(current);
    std::vector<std::string> out;
    for (auto& p : parts) if (std::any_of(p.begin(), p.end(), uni::is_alnum)) out.push_back(uni::encode(p));
    return out;
}

std::string m22_finished(const std::string& text) {
    U t = uni::decode(text);
    while (!t.empty() && space_or_bom(t.back())) t.pop_back();
    if (t.empty()) return text;
    size_t s = t.size();
    while (s > 0 && !space_or_bom(t[s - 1])) --s;
    const U last = t.substr(s);
    bool marked;
    if (std::any_of(last.begin(), last.end(), uni::is_alnum)) {
        static const U CLOSE = U"\"'”’)]»";
        U r = last;
        while (!r.empty() && CLOSE.find(r.back()) != U::npos) r.pop_back();
        static const U MARKS = U".!?…,;:";
        marked = !r.empty() && MARKS.find(r.back()) != U::npos;
    } else {
        marked = std::any_of(last.begin(), last.end(), [](char32_t c) { return c == '.' || c == '!' || c == '?' || c == 0x2026; }) ||
                 last == U"," || last == U";" || last == U":";
    }
    return marked ? text : uni::encode(t) + ".";
}

std::vector<std::string> m22_shorter(const std::string& text) {
    const U t = uni::decode(text);
    std::vector<U> pieces;                                              // _CLAUSE_END (?<=[,;:—])\s+
    size_t start = 0;
    for (size_t i = 0; i < t.size(); ++i) {
        if (!uni::is_space(t[i]) || i == 0) continue;
        const char32_t p = t[i - 1];
        if (p == ',' || p == ';' || p == ':' || p == 0x2014) {
            size_t j = i; while (j < t.size() && uni::is_space(t[j])) ++j;
            pieces.push_back(t.substr(start, i - start));
            start = j; i = j - 1;
        }
    }
    pieces.push_back(t.substr(start));
    std::vector<std::string> out;
    if (pieces.size() > 1) { for (auto& p : pieces) out.push_back(uni::encode(p)); return out; }
    std::vector<U> words; start = 0;
    for (size_t i = 0; i <= t.size(); ++i)
        if (i == t.size() || t[i] == ' ') { words.push_back(t.substr(start, i - start)); start = i + 1; }
    if (words.size() < 2) return out;
    const size_t half = (words.size() + 1) / 2;
    auto join = [&](size_t from, size_t to) {
        U s;
        for (size_t i = from; i < to; ++i) { if (i > from) s.push_back(' '); s += words[i]; }
        return uni::encode(s);
    };
    out.push_back(join(0, half)); out.push_back(join(half, words.size()));
    return out;
}
