#include "unicode.h"

#include <algorithm>
#include <unordered_map>

#include "unicode_tables.inc"

namespace uni {
namespace {

template <size_t N>
bool in_ranges(const uint32_t (&r)[N][2], char32_t c) {
    size_t lo = 0, hi = N;
    while (lo < hi) {                                   // first range whose end >= c
        const size_t mid = (lo + hi) / 2;
        if (r[mid][1] < c) lo = mid + 1; else hi = mid;
    }
    return lo < N && r[lo][0] <= c;
}

struct Tables {
    std::unordered_map<char32_t, std::pair<char32_t, char32_t>> decomp;
    std::unordered_map<char32_t, uint8_t> ccc;
    std::unordered_map<uint64_t, char32_t> compose;
    Tables() {
        for (const auto& d : kDecomp) decomp[d.cp] = {d.a, d.b};
        for (const auto& c : kCcc) ccc[c.cp] = c.ccc;
        for (const auto& c : kCompose) compose[(uint64_t(c.a) << 32) | c.b] = c.cp;
    }
};
const Tables& T() { static const Tables t; return t; }

// Hangul syllables (algorithmic, as unicodedata)
constexpr char32_t SBase = 0xAC00, LBase = 0x1100, VBase = 0x1161, TBase = 0x11A7;
constexpr int LCount = 19, VCount = 21, TCount = 28, NCount = VCount * TCount, SCount = LCount * NCount;

uint8_t ccc_of(char32_t c) {
    const auto& m = T().ccc;
    const auto it = m.find(c);
    return it == m.end() ? 0 : it->second;
}

void decompose_into(char32_t c, U& out) {
    if (c >= SBase && c < SBase + SCount) {
        const int s = int(c - SBase);
        out.push_back(LBase + s / NCount);
        out.push_back(VBase + (s % NCount) / TCount);
        if (s % TCount) out.push_back(TBase + s % TCount);
        return;
    }
    const auto& m = T().decomp;
    const auto it = m.find(c);
    if (it == m.end()) { out.push_back(c); return; }
    decompose_into(it->second.first, out);
    if (it->second.second) decompose_into(it->second.second, out);
}
}  // namespace

U decode(const std::string& s) {
    U out;
    out.reserve(s.size());
    for (size_t i = 0; i < s.size();) {
        const unsigned char c = s[i];
        char32_t cp; int n;
        if (c < 0x80) { cp = c; n = 1; }
        else if ((c >> 5) == 6) { cp = c & 0x1F; n = 2; }
        else if ((c >> 4) == 14) { cp = c & 0x0F; n = 3; }
        else if ((c >> 3) == 30) { cp = c & 0x07; n = 4; }
        else { ++i; out.push_back(0xFFFD); continue; }
        if (i + n > s.size()) { out.push_back(0xFFFD); break; }
        bool ok = true;
        for (int k = 1; k < n; ++k) {
            const unsigned char d = s[i + k];
            if ((d >> 6) != 2) { ok = false; break; }
            cp = (cp << 6) | (d & 0x3F);
        }
        if (!ok) { out.push_back(0xFFFD); ++i; continue; }
        out.push_back(cp); i += n;
    }
    return out;
}

std::string encode(const U& u) {
    std::string out;
    out.reserve(u.size() * 2);
    for (char32_t cp : u) {
        if (cp < 0x80) out += char(cp);
        else if (cp < 0x800) { out += char(0xC0 | (cp >> 6)); out += char(0x80 | (cp & 0x3F)); }
        else if (cp < 0x10000) { out += char(0xE0 | (cp >> 12)); out += char(0x80 | ((cp >> 6) & 0x3F)); out += char(0x80 | (cp & 0x3F)); }
        else { out += char(0xF0 | (cp >> 18)); out += char(0x80 | ((cp >> 12) & 0x3F)); out += char(0x80 | ((cp >> 6) & 0x3F)); out += char(0x80 | (cp & 0x3F)); }
    }
    return out;
}

U nfd(const U& s) {
    U out;
    for (char32_t c : s) decompose_into(c, out);
    // canonical ordering: stable sort of each run of non-starters by combining class
    for (size_t i = 0; i < out.size();) {
        if (ccc_of(out[i]) == 0) { ++i; continue; }
        size_t j = i;
        while (j < out.size() && ccc_of(out[j]) != 0) ++j;
        std::stable_sort(out.begin() + i, out.begin() + j, [](char32_t a, char32_t b) { return ccc_of(a) < ccc_of(b); });
        i = j;
    }
    return out;
}

char32_t compose(char32_t a, char32_t b) {        // primary composite of a + b, or 0
    if (a >= LBase && a < LBase + LCount && b >= VBase && b < VBase + VCount)
        return SBase + ((a - LBase) * VCount + (b - VBase)) * TCount;
    if (a >= SBase && a < SBase + SCount && (a - SBase) % TCount == 0 && b > TBase && b < TBase + TCount) return a + (b - TBase);
    const auto& comp = T().compose;
    const auto it = comp.find((uint64_t(a) << 32) | b);
    return it == comp.end() ? 0 : it->second;
}

U nfc(const U& s) {
    const U d = nfd(s);
    U out;
    out.reserve(d.size());
    size_t starter = std::string::npos;         // position in out of the last starter
    int last = -1;                              // ccc of the last character appended
    for (char32_t c : d) {
        const int cc = ccc_of(c);
        if (starter != std::string::npos) {
            // c combines with the starter unless blocked: something in between with ccc 0 or ccc >= cc
            const bool adjacent = out.size() - 1 == starter;
            if (adjacent || (last != 0 && last < cc)) {
                const char32_t composite = compose(out[starter], c);
                if (composite) { out[starter] = composite; continue; }
            }
        }
        if (cc == 0) starter = out.size();
        out.push_back(c);
        last = cc;
    }
    return out;
}

bool is_space(char32_t c) { return in_ranges(kSpace, c); }
bool is_alnum(char32_t c) { return in_ranges(kAlnum, c); }
bool is_alpha(char32_t c) { return in_ranges(kAlpha, c); }
bool is_word(char32_t c) { return in_ranges(kWord, c); }
bool is_cf(char32_t c) { return in_ranges(kCf, c); }
}  // namespace uni
