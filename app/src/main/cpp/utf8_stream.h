// Header-only, dependency-free UTF-8 helpers used by the streaming generation loops.
// Kept free of JNI/llama headers so they can be unit-tested on the host (see tests/utf8_stream_test.cpp).
#pragma once

#include <cstddef>
#include <string>

namespace airi_utf8 {

// Length of the sequence introduced by lead byte `c`, or 0 if `c` cannot start a sequence.
// C0/C1 (overlong) and F5..FF are never valid leads.
inline size_t seq_len(unsigned char c) {
    if (c < 0x80) return 1;
    if (c >= 0xC2 && c <= 0xDF) return 2;
    if (c >= 0xE0 && c <= 0xEF) return 3;
    if (c >= 0xF0 && c <= 0xF4) return 4;
    return 0;
}

// Is `b` an acceptable byte at position `k` (>=1) of a sequence that starts with `lead`?
inline bool cont_ok(unsigned char lead, size_t k, unsigned char b) {
    if (k == 1) {
        unsigned char lo = 0x80, hi = 0xBF;
        if (lead == 0xE0) lo = 0xA0;       // no overlong 3-byte
        else if (lead == 0xED) hi = 0x9F;  // no UTF-16 surrogates
        else if (lead == 0xF0) lo = 0x90;  // no overlong 4-byte
        else if (lead == 0xF4) hi = 0x8F;  // <= U+10FFFF
        return b >= lo && b <= hi;
    }
    return (b & 0xC0) == 0x80;
}

// Makes the longest possible prefix of `s` valid standard UTF-8 and returns its length.
//  * Complete valid sequences are kept.
//  * An invalid byte is REPLACED in place by U+FFFD (EF BF BD) instead of blocking the stream.
//  * A genuinely incomplete sequence at the very end (<= 3 bytes) is NOT included in the result:
//    it stays in `s` after the returned prefix so the next token can complete it.
// Callers emit s[0, ret) and erase it from the buffer.
inline size_t take_valid_prefix(std::string& s) {
    size_t i = 0;
    while (i < s.size()) {
        const unsigned char c = static_cast<unsigned char>(s[i]);
        const size_t need = seq_len(c);
        if (need == 0) {  // stray continuation byte / invalid lead
            s.replace(i, 1, "\xEF\xBF\xBD");
            i += 3;
            continue;
        }
        if (need == 1) { ++i; continue; }
        const size_t avail = s.size() - i;
        const size_t check = avail < need ? avail : need;
        bool ok = true;
        for (size_t k = 1; k < check; ++k) {
            if (!cont_ok(c, k, static_cast<unsigned char>(s[i + k]))) { ok = false; break; }
        }
        if (!ok) {  // lead byte followed by a bad continuation: drop only the lead
            s.replace(i, 1, "\xEF\xBF\xBD");
            i += 3;
            continue;
        }
        if (avail < need) return i;  // valid but incomplete: wait for more bytes
        i += need;
    }
    return i;
}

// Final text handed back to Java: valid UTF-8 only; an incomplete tail is dropped.
inline void sanitize_final(std::string& s) {
    const size_t n = take_valid_prefix(s);
    s.resize(n);
}

// Decode VALID standard UTF-8 (as produced by take_valid_prefix) to UTF-16.
inline std::u16string to_utf16(const char* data, size_t len) {
    std::u16string out;
    out.reserve(len);
    size_t i = 0;
    while (i < len) {
        const unsigned char c = static_cast<unsigned char>(data[i]);
        const size_t need = seq_len(c);
        if (need == 0 || i + need > len) { out.push_back(0xFFFD); ++i; continue; }
        char32_t cp;
        if (need == 1)      cp = c;
        else if (need == 2) cp = ((c & 0x1Fu) << 6) | (static_cast<unsigned char>(data[i + 1]) & 0x3Fu);
        else if (need == 3) cp = ((c & 0x0Fu) << 12) | ((static_cast<unsigned char>(data[i + 1]) & 0x3Fu) << 6) |
                                 (static_cast<unsigned char>(data[i + 2]) & 0x3Fu);
        else                cp = ((c & 0x07u) << 18) | ((static_cast<unsigned char>(data[i + 1]) & 0x3Fu) << 12) |
                                 ((static_cast<unsigned char>(data[i + 2]) & 0x3Fu) << 6) |
                                 (static_cast<unsigned char>(data[i + 3]) & 0x3Fu);
        i += need;
        if (cp >= 0x10000) {
            cp -= 0x10000;
            out.push_back(static_cast<char16_t>(0xD800 + (cp >> 10)));
            out.push_back(static_cast<char16_t>(0xDC00 + (cp & 0x3FF)));
        } else {
            out.push_back(static_cast<char16_t>(cp));  // U+0000 is fine in UTF-16 (no C0 80 hack needed)
        }
    }
    return out;
}

}  // namespace airi_utf8
