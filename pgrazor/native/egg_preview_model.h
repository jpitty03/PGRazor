#pragma once
#include <cstddef>
#include <cstdint>
// Egg Preview: the species and IVs an egg will hatch into, worked out from data the game already holds
// for the egg's possible-hatch list (PokemonProto.eggDistribution_). Pure: copied values in, a result out;
// no game, Android or managed-object access.
//
// In the inspected game (0.439.0) every list entry's PokemonDisplay.DisplayId equals the egg's
// creationTimeMs_ (within 1 ms) except one, whose DisplayId has nonzero upper 16 bits. That entry is
// the hatch, and its DisplayId seeds a 48-bit linear congruential generator whose 4th-6th outputs give
// attack/defense/stamina 10-15. Verified against one real hatch (same egg ID: Chingling 15/12/12) and
// reproduced for 13 saved eggs. Anything that does not match the pattern exactly is reported as
// unavailable rather than guessed. Shiny and CP are not predicted.
namespace pgr_egg_preview {
constexpr int kAlgorithmVersion = 1;
constexpr size_t kMinEntries = 2, kMaxEntries = 64;
constexpr int kMaxSpecies = 4096, kMinIvLevel = 30;

struct Entry { int species = 0; uint64_t display_id = 0; int gender = 0; };  // gender: 0 unset, 1 male, 2 female, 3 genderless
struct Input {
  bool is_egg = false;
  uint64_t egg_id = 0, creation_ms = 0;
  int trainer_level = -1;  // -1: not known
  const Entry *entries = nullptr;
  size_t count = 0;
};
enum Status { UNAVAILABLE = 0, SPECIES_ONLY = 1, SPECIES_AND_IVS = 2 };
enum Reason {
  R_OK = 0, R_NOT_EGG, R_NO_ID, R_NO_CREATION, R_ENTRY_COUNT, R_SPECIES_RANGE,
  R_NO_CANDIDATE, R_AMBIGUOUS, R_CANDIDATE_LOW_BITS, R_LEVEL_UNKNOWN, R_LEVEL_LOW
};
inline const char *reason_name(Reason r) {
  static const char *const names[] = {"ok", "not an egg", "no egg id", "no creation time", "pool size",
                                      "species out of range", "no hatch entry", "several hatch entries",
                                      "hatch entry without seed", "trainer level unknown", "trainer level below 30"};
  return unsigned(r) < sizeof(names) / sizeof(names[0]) ? names[r] : "unknown";
}
struct Ivs { int attack = -1, defense = -1, stamina = -1, percent = -1; };
struct Result {
  Status status = UNAVAILABLE;
  Reason reason = R_OK;
  int index = -1, species = 0, gender = 0;
  Ivs ivs;
};

// Rounded IV percentage, as the game's appraisal rounds it (39 -> 87, 45 -> 100).
inline int percent_of(int total) { return (total * 200 + 45) / 90; }

// The three IVs seeded by a hatch entry's DisplayId. Unsigned 64-bit throughout; the wrap of the
// multiplication is intended and the 48-bit mask keeps the bits that matter.
inline Ivs ivs_of(uint64_t display_id) {
  constexpr uint64_t mask = (UINT64_C(1) << 48) - 1;
  uint64_t state = (display_id & mask) ^ UINT64_C(0x18A83B219516);
  auto next = [&](unsigned bits) -> uint32_t {
    state = (state * UINT64_C(0x5DEECE66D) + UINT64_C(11)) & mask;
    return static_cast<uint32_t>(state >> (48 - bits));
  };
  next(1);
  next(1);
  next(24);
  Ivs v;
  v.attack = 10 + int(next(31) % 6);
  v.defense = 10 + int(next(31) % 6);
  v.stamina = 10 + int(next(31) % 6);
  v.percent = percent_of(v.attack + v.defense + v.stamina);
  return v;
}

inline Result predict(const Input &in) {
  Result r;
  auto fail = [&](Reason why) { r = Result{}; r.reason = why; return r; };
  if (!in.is_egg) return fail(R_NOT_EGG);
  if (!in.egg_id) return fail(R_NO_ID);
  if (!in.creation_ms) return fail(R_NO_CREATION);
  if (!in.entries || in.count < kMinEntries || in.count > kMaxEntries) return fail(R_ENTRY_COUNT);
  int found = -1;
  for (size_t i = 0; i < in.count; ++i) {
    const Entry &e = in.entries[i];
    if (e.species < 1 || e.species > kMaxSpecies) return fail(R_SPECIES_RANGE);
    const uint64_t d = e.display_id, c = in.creation_ms;
    const uint64_t diff = d >= c ? d - c : c - d;
    if (diff <= 1) continue;
    if (found >= 0) return fail(R_AMBIGUOUS);
    found = int(i);
  }
  if (found < 0) return fail(R_NO_CANDIDATE);
  const Entry &hatch = in.entries[found];
  if (!(hatch.display_id >> 48)) return fail(R_CANDIDATE_LOW_BITS);
  r.index = found;
  r.species = hatch.species;
  r.gender = hatch.gender >= 0 && hatch.gender <= 3 ? hatch.gender : 0;
  r.status = SPECIES_ONLY;
  if (in.trainer_level < 0) { r.reason = R_LEVEL_UNKNOWN; return r; }
  if (in.trainer_level < kMinIvLevel) { r.reason = R_LEVEL_LOW; return r; }
  r.ivs = ivs_of(hatch.display_id);
  r.status = SPECIES_AND_IVS;
  r.reason = R_OK;
  return r;
}
}  // namespace pgr_egg_preview
