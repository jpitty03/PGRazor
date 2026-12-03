#pragma once
#include <cstdint>
#include <cstring>
#include <string>

// Pure display policy for the trainer-name override; no IL2CPP, no transport, no locks.
//
// The Java side sends "N1\n<hide>\n<custom>\n<real>", where <hide> is '0' or '1' and the two names
// contain no CR/LF. Everything here is defensive: a malformed slot is rejected instead of guessing.
namespace pgr_trainer_name {

constexpr size_t kMaxName = 64;   // mirrors Control.PGR_TRAINER_NAME_MAX (UTF-16 code units)
constexpr size_t kMaxText = 256;  // largest Text value the registry reads back
constexpr size_t kMaxBytes = 4 * kMaxText;

struct Policy {
  bool hide = false;
  bool active = false;    // hide takes priority; a custom name merely needs to be non-empty
  std::string custom;     // UTF-8
  std::string real;       // UTF-8; memory-only, never persisted by the mod
  std::u16string real16;  // exact match target
};

inline bool to_utf16(const std::string &in, std::u16string &out) {
  out.clear();
  size_t i = 0;
  while (i < in.size() && out.size() < kMaxName) {
    const uint8_t c = static_cast<uint8_t>(in[i++]);
    uint32_t cp = 0;
    if (c < 0x80) {
      cp = c;
    } else if ((c & 0xE0) == 0xC0) {
      if (i >= in.size()) return false;
      cp = uint32_t(c & 0x1F) << 6 | (uint8_t(in[i++]) & 0x3Fu);
      if (cp < 0x80) return false;
    } else if ((c & 0xF0) == 0xE0) {
      if (i + 1 >= in.size()) return false;
      cp = uint32_t(c & 0x0F) << 12 | (uint8_t(in[i]) & 0x3Fu) << 6 | (uint8_t(in[i + 1]) & 0x3Fu);
      i += 2;
      if (cp < 0x800 || (cp >= 0xD800 && cp <= 0xDFFF)) return false;
    } else if ((c & 0xF8) == 0xF0) {
      if (i + 2 >= in.size()) return false;
      cp = uint32_t(c & 0x07) << 18 | (uint8_t(in[i]) & 0x3Fu) << 12 |
           (uint8_t(in[i + 1]) & 0x3Fu) << 6 | (uint8_t(in[i + 2]) & 0x3Fu);
      i += 3;
      if (cp < 0x10000 || cp > 0x10FFFF) return false;
    } else {
      return false;
    }
    if (cp >= 0x10000) {
      cp -= 0x10000;
      out.push_back(char16_t(0xD800 + (cp >> 10)));
      out.push_back(char16_t(0xDC00 + (cp & 0x3FF)));
    } else {
      out.push_back(char16_t(cp));
    }
  }
  return i == in.size();
}

inline std::string from_utf16(const uint16_t *chars, size_t count) {
  std::string out;
  out.reserve(count);
  for (size_t i = 0; i < count && i < kMaxText; i++) {
    uint32_t cp = chars[i];
    if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < count) {
      const uint32_t low = chars[i + 1];
      if (low >= 0xDC00 && low <= 0xDFFF) {
        cp = 0x10000 + ((cp - 0xD800) << 10) + (low - 0xDC00);
        ++i;
      }
    } else if (cp >= 0xD800 && cp <= 0xDFFF) {
      cp = 0xFFFD;
    }
    if (cp < 0x80) {
      out.push_back(char(cp));
    } else if (cp < 0x800) {
      out.push_back(char(0xC0 | (cp >> 6)));
      out.push_back(char(0x80 | (cp & 0x3F)));
    } else if (cp < 0x10000) {
      out.push_back(char(0xE0 | (cp >> 12)));
      out.push_back(char(0x80 | ((cp >> 6) & 0x3F)));
      out.push_back(char(0x80 | (cp & 0x3F)));
    } else {
      out.push_back(char(0xF0 | (cp >> 18)));
      out.push_back(char(0x80 | ((cp >> 12) & 0x3F)));
      out.push_back(char(0x80 | ((cp >> 6) & 0x3F)));
      out.push_back(char(0x80 | (cp & 0x3F)));
    }
  }
  return out;
}

inline bool has_control(const std::string &value) {
  for (char ch : value) {
    const uint8_t c = static_cast<uint8_t>(ch);
    if (c == '\r' || c == '\n' || c < 0x20) return true;
  }
  return false;
}

inline bool parse(const char *buf, uint32_t length, Policy &out) {
  out = Policy{};
  if (buf == nullptr || length < 4 || length > 4 * kMaxBytes) return false;
  if (std::memcmp(buf, "N1\n", 3) != 0) return false;
  uint32_t at = 3;
  if (at >= length || (buf[at] != '0' && buf[at] != '1') || at + 1 >= length || buf[at + 1] != '\n')
    return false;
  out.hide = buf[at] == '1';
  at += 2;

  const uint32_t custom_start = at;
  while (at < length && buf[at] != '\n') ++at;
  if (at >= length) return false;
  out.custom.assign(buf + custom_start, at - custom_start);
  ++at;

  const uint32_t real_start = at;
  while (at < length && buf[at] != '\n') ++at;
  if (at != length) return false;  // a trailing separator means a truncated or extra field
  out.real.assign(buf + real_start, at - real_start);

  if (out.custom.size() > kMaxBytes || out.real.size() > kMaxBytes) return false;
  if (has_control(out.custom) || has_control(out.real)) return false;
  std::u16string decoded;
  if (!to_utf16(out.custom, decoded)) return false;  // bounded, valid UTF-8 or rejected
  if (!to_utf16(out.real, out.real16)) return false;
  out.active = out.hide || !out.custom.empty();
  return true;
}

// What the label should read while the override is active. Hide wins over a custom name, and an
// empty custom name falls back to the real one (which the hook then forwards untouched).
inline std::string effective(const Policy &policy) {
  if (policy.hide) return std::string();
  if (!policy.custom.empty()) return policy.custom;
  return policy.real;
}

inline bool same_text(const uint16_t *chars, size_t count, const std::u16string &name) {
  if (chars == nullptr || name.empty() || count != name.size()) return false;
  return std::memcmp(chars, name.data(), name.size() * sizeof(uint16_t)) == 0;
}

// A registry entry may be rewritten only when it still shows what we last wrote, or when the game has
// just reset it to the real name. A Text reused for unrelated copy is left alone.
inline bool reapply_allowed(const std::string &current, const std::string &applied,
                            const std::string &real) {
  return current == applied || current == real;
}

}  // namespace pgr_trainer_name
