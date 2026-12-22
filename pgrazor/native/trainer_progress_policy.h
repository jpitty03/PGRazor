#pragma once
#include <cstdint>
#include <cstddef>

namespace pgr_progress {
// "P|token" of transport string slot 32 (TrainerProgress.java); 0 for any other command.
inline uint64_t parse(const char *text, size_t length) {
  if (length < 3 || length > 21 || text[0] != 'P' || text[1] != '|') return 0;
  uint64_t v = 0;
  for (size_t i = 2; i < length; i++) {
    if (text[i] < '0' || text[i] > '9') return 0;
    v = v * 10 + uint64_t(text[i] - '0');
  }
  return v;
}
// Event medals and the numbered collections start at 1000: they have no steps to work on.
inline bool lasting_medal(int id) { return id > 0 && id < 1000; }
// One hex digit per species: 1 seen, 2 caught, 4 caught shiny, 8 lucky.
inline char dex_mark(bool seen, bool caught, bool shiny, bool lucky) {
  return "0123456789abcdef"[(seen ? 1 : 0) | (caught ? 2 : 0) | (shiny ? 4 : 0) | (lucky ? 8 : 0)];
}
}  // namespace pgr_progress
