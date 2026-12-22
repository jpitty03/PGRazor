#pragma once
#include <cstdint>
#include <string>
#include <vector>

// The rename commands of transport string slot 32 (RenamePokemon.java):
//   "N|token|number|id|old|new"  rename one Pokemon; old and new are hex UTF-8, empty = no nickname
//   "R|token|number|id,id,..."   PvP ranks of up to kMaxRanks Pokemon
//   "T|token|number|id,id,...|tag|1"  put the tag (hex UTF-8 name) on up to kMaxRanks Pokemon; 0 takes it off
namespace pgr_rename {
constexpr size_t kMaxRanks = 40, kMaxNameBytes = 128;
struct Command {
  char kind = 0;
  uint64_t token = 0, number = 0;
  std::vector<uint64_t> ids;
  std::string from, to;  // T: to is the tag name
  bool add = false;
};

inline bool digits(const std::string &s, uint64_t &out) {
  if (s.empty() || s.size() > 20) return false;
  out = 0;
  for (char c : s) {
    if (c < '0' || c > '9') return false;
    const uint64_t d = uint64_t(c - '0');
    if (out > (UINT64_MAX - d) / 10) return false;
    out = out * 10 + d;
  }
  return true;
}
inline std::vector<std::string> split(const std::string &s, char by) {
  std::vector<std::string> out(1);
  for (char c : s) { if (c == by) out.emplace_back(); else out.back() += c; }
  return out;
}
inline bool unhex(const std::string &s, std::string &out) {
  if (s.size() % 2 || s.size() / 2 > kMaxNameBytes) return false;
  out.clear();
  auto value = [](char c) { return c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : -1; };
  for (size_t i = 0; i < s.size(); i += 2) {
    const int a = value(s[i]), b = value(s[i + 1]);
    if (a < 0 || b < 0 || (a << 4 | b) < 32) return false;
    out += char(a << 4 | b);
  }
  return true;
}
inline bool parse(const char *text, size_t length, Command &out) {
  out = Command{};
  const auto part = split(std::string(text, length), '|');
  if (part.size() < 4 || part[0].size() != 1 || !digits(part[1], out.token) || !out.token || !digits(part[2], out.number)) return false;
  const char kind = part[0][0];
  if (!(kind == 'N' && part.size() == 6) && !(kind == 'R' && part.size() == 4) && !(kind == 'T' && part.size() == 6)) return false;
  for (const auto &one : split(part[3], ',')) {
    uint64_t id = 0;
    if (!digits(one, id) || !id || out.ids.size() >= kMaxRanks) return false;
    out.ids.push_back(id);
  }
  if (kind == 'N' && (out.ids.size() != 1 || !unhex(part[4], out.from) || !unhex(part[5], out.to) || out.from == out.to)) return false;
  if (kind == 'T') {
    if (!unhex(part[4], out.to) || out.to.empty() || (part[5] != "0" && part[5] != "1")) return false;
    out.add = part[5] == "1";
  }
  out.kind = kind;
  return true;
}
}  // namespace pgr_rename
