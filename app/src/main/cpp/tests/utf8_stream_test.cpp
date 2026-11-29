// Host test: g++ -std=c++17 -I.. utf8_stream_test.cpp -o /tmp/utf8_test && /tmp/utf8_test
#include "utf8_stream.h"
#include <cstdio>
#include <cstdlib>

static int g_fail = 0;
#define CHECK(cond) do { if (!(cond)) { std::printf("FAIL line %d: %s\n", __LINE__, #cond); g_fail++; } } while (0)

using airi_utf8::take_valid_prefix;
using airi_utf8::sanitize_final;
using airi_utf8::to_utf16;

int main() {
    // Arabic split across two tokens: "ب" = D8 A8.
    { std::string s = "\xD8"; CHECK(take_valid_prefix(s) == 0); CHECK(s == "\xD8");
      s += "\xA8"; CHECK(take_valid_prefix(s) == 2); }

    // Emoji (4 bytes) arriving one byte at a time: F0 9F 98 80.
    { std::string s; const char* e = "\xF0\x9F\x98\x80";
      for (int i = 0; i < 3; ++i) { s.push_back(e[i]); CHECK(take_valid_prefix(s) == 0); CHECK(s.size() == (size_t)i + 1); }
      s.push_back(e[3]); CHECK(take_valid_prefix(s) == 4);
      auto u = to_utf16(s.data(), 4); CHECK(u.size() == 2 && u[0] == 0xD83D && u[1] == 0xDE00); }

    // Orphan continuation byte 0x80 must NOT block later text (audit 10.1 freeze).
    { std::string s = "ab\x80" "cd"; size_t n = take_valid_prefix(s);
      CHECK(n == s.size()); CHECK(s == "ab\xEF\xBF\xBD" "cd"); }

    // Orphan byte followed by a valid Arabic letter.
    { std::string s = "\x80\xD8\xA8"; size_t n = take_valid_prefix(s);
      CHECK(n == s.size()); CHECK(s == "\xEF\xBF\xBD\xD8\xA8"); }

    // Lead byte followed by a non-continuation: lead replaced, next char kept.
    { std::string s = "\xE2" "A"; size_t n = take_valid_prefix(s);
      CHECK(n == s.size()); CHECK(s == "\xEF\xBF\xBD" "A"); }

    // Overlong / surrogate / > U+10FFFF are rejected, not forwarded.
    { std::string s = "\xC0\x80"; take_valid_prefix(s); CHECK(s.find('\xC0') == std::string::npos); }
    { std::string s = "\xED\xA0\x80"; take_valid_prefix(s); CHECK(s.find('\xED') == std::string::npos); }
    { std::string s = "\xF4\x90\x80\x80"; take_valid_prefix(s); CHECK(s.find('\xF4') == std::string::npos); }

    // Incomplete tail after valid text: prefix emitted, tail kept.
    { std::string s = "hello \xD8\xA8\xD8"; size_t n = take_valid_prefix(s);
      CHECK(n == 8); CHECK(s.substr(n) == "\xD8"); }

    // sanitize_final drops a truncated tail.
    { std::string s = "ok\xF0\x9F"; sanitize_final(s); CHECK(s == "ok"); }

    // Mixed Arabic + emoji + ASCII + NUL round-trips through UTF-16.
    { std::string s = std::string("a") + "\xD9\x85\xD8\xB1" + "\xF0\x9F\x98\x80" + std::string(1, '\0') + "z";
      size_t n = take_valid_prefix(s); CHECK(n == s.size());
      auto u = to_utf16(s.data(), s.size()); CHECK(u.size() == 7); CHECK(u[1] == 0x0645 && u[2] == 0x0631 && u[6] == 'z'); }

    if (g_fail == 0) std::printf("all utf8 tests passed\n");
    return g_fail == 0 ? 0 : 1;
}
