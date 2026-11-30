#include "egg_preview_model.h"
#include "egg_preview.h"
#include <cassert>
#include <cstdio>
#include <cstring>
#include <vector>
using namespace pgr_egg_preview;

// Minimized pre-hatch eggs from 0.439.0 (synthetic timestamps; no egg IDs, accounts or places). Only
// fixture 2 (Chingling, species 433) is a confirmed hatch; the rest pin the calculation.
struct Fixture { uint64_t creation; int species; int iv[3]; int percent; std::vector<Entry> entries; };
static const std::vector<Fixture> &fixtures() {
  static const std::vector<Fixture> f = {
   {UINT64_C(1700000000000),957,{13,11,12},80,{{636,UINT64_C(1700000000000)},{935,UINT64_C(1700000000000)},{957,UINT64_C(3873256877666349175)},{679,UINT64_C(1700000000000)},{996,UINT64_C(1700000000000)},{859,UINT64_C(1700000000000)},{147,UINT64_C(1700000000000)}}},
   {UINT64_C(1700000001000),935,{14,12,11},82,{{636,UINT64_C(1700000001001)},{935,UINT64_C(9303705135175061792)},{957,UINT64_C(1700000001001)},{679,UINT64_C(1700000001001)},{996,UINT64_C(1700000001001)},{859,UINT64_C(1700000001001)},{147,UINT64_C(1700000001001)}}},
   {UINT64_C(1700000002000),433,{15,12,12},87,{{433,UINT64_C(7146051518079530558)},{440,UINT64_C(1700000002000)},{406,UINT64_C(1700000002000)},{302,UINT64_C(1700000002000)},{236,UINT64_C(1700000002000)}}},
   {UINT64_C(1700000003000),551,{14,10,13},82,{{551,UINT64_C(17212869000077387438)},{629,UINT64_C(1700000003000)},{944,UINT64_C(1700000003000)},{674,UINT64_C(1700000003000)},{757,UINT64_C(1700000003000)},{965,UINT64_C(1700000003000)}}},
   {UINT64_C(1700000004000),996,{12,14,11},82,{{636,UINT64_C(1700000004000)},{935,UINT64_C(1700000004000)},{957,UINT64_C(1700000004000)},{679,UINT64_C(1700000004000)},{996,UINT64_C(3250157623063162084)},{859,UINT64_C(1700000004000)},{147,UINT64_C(1700000004000)}}},
   {UINT64_C(1700000005000),371,{10,14,14},84,{{443,UINT64_C(1700000005000)},{848,UINT64_C(1700000005000)},{621,UINT64_C(1700000005000)},{371,UINT64_C(2035051698916854205)},{780,UINT64_C(1700000005000)}}},
   {UINT64_C(1700000006000),944,{13,13,15},91,{{551,UINT64_C(1700000006000)},{629,UINT64_C(1700000006000)},{944,UINT64_C(10511678423654110274)},{674,UINT64_C(1700000006000)},{757,UINT64_C(1700000006000)},{965,UINT64_C(1700000006000)}}},
   {UINT64_C(1700000007000),155,{15,14,11},89,{{1,UINT64_C(1700000007001)},{4,UINT64_C(1700000007001)},{7,UINT64_C(1700000007001)},{152,UINT64_C(1700000007001)},{155,UINT64_C(341999033038145539)},{158,UINT64_C(1700000007001)},{252,UINT64_C(1700000007001)},{255,UINT64_C(1700000007001)},{258,UINT64_C(1700000007001)},{387,UINT64_C(1700000007001)},{390,UINT64_C(1700000007001)},{393,UINT64_C(1700000007001)},{495,UINT64_C(1700000007001)},{498,UINT64_C(1700000007001)},{501,UINT64_C(1700000007001)},{650,UINT64_C(1700000007001)},{653,UINT64_C(1700000007001)},{656,UINT64_C(1700000007001)},{722,UINT64_C(1700000007001)},{725,UINT64_C(1700000007001)},{728,UINT64_C(1700000007001)},{810,UINT64_C(1700000007001)},{813,UINT64_C(1700000007001)},{816,UINT64_C(1700000007001)},{906,UINT64_C(1700000007001)},{909,UINT64_C(1700000007001)},{912,UINT64_C(1700000007001)}}},
   {UINT64_C(1700000008000),147,{10,15,10},78,{{636,UINT64_C(1700000008001)},{935,UINT64_C(1700000008001)},{957,UINT64_C(1700000008001)},{679,UINT64_C(1700000008001)},{996,UINT64_C(1700000008001)},{859,UINT64_C(1700000008001)},{147,UINT64_C(1866408253702315099)}}},
   {UINT64_C(1700000009000),872,{12,13,12},82,{{636,UINT64_C(1700000009000)},{876,UINT64_C(1700000009000)},{876,UINT64_C(1700000009000)},{872,UINT64_C(17743664405995237036)},{926,UINT64_C(1700000009000)},{446,UINT64_C(1700000009000)},{850,UINT64_C(1700000009000)},{942,UINT64_C(1700000009000)}}},
   {UINT64_C(1700000010000),996,{13,14,13},89,{{636,UINT64_C(1700000010000)},{935,UINT64_C(1700000010000)},{957,UINT64_C(1700000010000)},{679,UINT64_C(1700000010000)},{996,UINT64_C(18106403472832120231)},{859,UINT64_C(1700000010000)},{147,UINT64_C(1700000010000)}}},
   {UINT64_C(1700000011000),935,{14,11,15},89,{{636,UINT64_C(1700000011000)},{935,UINT64_C(9417088670118070334)},{957,UINT64_C(1700000011000)},{679,UINT64_C(1700000011000)},{996,UINT64_C(1700000011000)},{859,UINT64_C(1700000011000)},{147,UINT64_C(1700000011000)}}},
   {UINT64_C(1700000012000),935,{15,14,14},96,{{636,UINT64_C(1700000012000)},{935,UINT64_C(4771078078517519698)},{957,UINT64_C(1700000012000)},{679,UINT64_C(1700000012000)},{996,UINT64_C(1700000012000)},{859,UINT64_C(1700000012000)},{147,UINT64_C(1700000012000)}}},
  };
  return f;
}
static Input input(uint64_t creation, const std::vector<Entry> &e, int level = 46) {
  Input in; in.is_egg = true; in.egg_id = 1; in.creation_ms = creation; in.trainer_level = level;
  in.entries = e.data(); in.count = e.size(); return in;
}

int main() {
  // Golden: the verified Chingling hatch.
  {
    std::vector<Entry> e = {{433, UINT64_C(7146051518079530558), 2}, {440, UINT64_C(1700000000000)}, {406, UINT64_C(1700000000000)},
                            {302, UINT64_C(1700000000000)}, {236, UINT64_C(1700000000000)}};
    const Result r = predict(input(UINT64_C(1700000000000), e));
    assert(r.status == SPECIES_AND_IVS && r.reason == R_OK && r.index == 0 && r.species == 433 && r.gender == 2);
    assert(r.ivs.attack == 15 && r.ivs.defense == 12 && r.ivs.stamina == 12 && r.ivs.percent == 87);
  }
  // Every saved egg reproduces its calculated result, and reordering the pool changes nothing.
  for (const Fixture &f : fixtures()) {
    const Result r = predict(input(f.creation, f.entries));
    assert(r.status == SPECIES_AND_IVS && r.species == f.species);
    assert(r.ivs.attack == f.iv[0] && r.ivs.defense == f.iv[1] && r.ivs.stamina == f.iv[2] && r.ivs.percent == f.percent);
    std::vector<Entry> rev(f.entries.rbegin(), f.entries.rend());
    const Result q = predict(input(f.creation, rev));
    assert(q.status == SPECIES_AND_IVS && q.species == f.species && q.ivs.attack == f.iv[0] && q.ivs.stamina == f.iv[2]);
    assert(q.index == int(f.entries.size()) - 1 - r.index);
  }
  const uint64_t c = UINT64_C(1700000000000), seed = UINT64_C(7146051518079530558);
  // Timestamp-like entries: within 1 ms either way. 2 ms away counts as a second hatch entry.
  for (int64_t delta : {-1, 0, 1}) {
    std::vector<Entry> e = {{433, seed}, {440, uint64_t(int64_t(c) + delta)}, {406, c}};
    assert(predict(input(c, e)).status == SPECIES_AND_IVS);
  }
  for (int64_t delta : {-2, 2}) {
    std::vector<Entry> e = {{433, seed}, {440, uint64_t(int64_t(c) + delta)}, {406, c}};
    const Result r = predict(input(c, e));
    assert(r.status == UNAVAILABLE && r.reason == R_AMBIGUOUS && r.species == 0 && r.ivs.attack == -1);
  }
  // No hatch entry, two hatch entries, a hatch entry without upper bits.
  { std::vector<Entry> e = {{433, c}, {440, c}}; assert(predict(input(c, e)).reason == R_NO_CANDIDATE); }
  { std::vector<Entry> e = {{433, seed}, {440, seed ^ 1}, {406, c}}; assert(predict(input(c, e)).reason == R_AMBIGUOUS); }
  { std::vector<Entry> e = {{433, UINT64_C(0x0000FFFFFFFFFFFF)}, {440, c}}; assert(predict(input(c, e)).reason == R_CANDIDATE_LOW_BITS); }
  // High bit set (a negative Int64 DisplayId in the game) is an ordinary seed.
  { std::vector<Entry> e = {{551, UINT64_C(17212869000077387438)}, {629, c}};
    const Result r = predict(input(c, e)); assert(r.status == SPECIES_AND_IVS && r.ivs.attack == 14 && r.ivs.defense == 10 && r.ivs.stamina == 13); }
  // Species bounds.
  for (int bad : {0, -1, 4097}) { std::vector<Entry> e = {{433, seed}, {bad, c}}; assert(predict(input(c, e)).reason == R_SPECIES_RANGE); }
  { std::vector<Entry> e = {{4096, seed}, {1, c}}; assert(predict(input(c, e)).species == 4096); }
  // Pool size: 1 and 65 refused, 2 and 64 accepted.
  { std::vector<Entry> e = {{433, seed}}; assert(predict(input(c, e)).reason == R_ENTRY_COUNT); }
  { std::vector<Entry> e(64, Entry{440, c}); e[10] = Entry{433, seed}; assert(predict(input(c, e)).index == 10); }
  { std::vector<Entry> e(65, Entry{440, c}); e[10] = Entry{433, seed}; assert(predict(input(c, e)).reason == R_ENTRY_COUNT); }
  { Input in = input(c, {}); in.entries = nullptr; in.count = 3; assert(predict(in).reason == R_ENTRY_COUNT); }
  // Egg fields.
  std::vector<Entry> ok = {{433, seed}, {440, c}};
  { Input in = input(c, ok); in.is_egg = false; assert(predict(in).reason == R_NOT_EGG); }
  { Input in = input(c, ok); in.egg_id = 0; assert(predict(in).reason == R_NO_ID); }
  { Input in = input(0, ok); assert(predict(in).reason == R_NO_CREATION); }
  // Trainer level: species alone below 30 or when unknown; IVs from 30.
  { const Result r = predict(input(c, ok, -1)); assert(r.status == SPECIES_ONLY && r.reason == R_LEVEL_UNKNOWN && r.species == 433 && r.ivs.attack == -1); }
  { const Result r = predict(input(c, ok, 29)); assert(r.status == SPECIES_ONLY && r.reason == R_LEVEL_LOW && r.ivs.percent == -1); }
  { const Result r = predict(input(c, ok, 30)); assert(r.status == SPECIES_AND_IVS && r.ivs.percent == 87); }
  // Gender outside the enum is unknown.
  { std::vector<Entry> e = {{433, seed, 7}, {440, c}}; assert(predict(input(c, e)).gender == 0); }
  // Rounded percentages.
  assert(percent_of(30) == 67 && percent_of(39) == 87 && percent_of(45) == 100 && percent_of(36) == 80 && percent_of(0) == 0);
  // Setting string (transport slot 27).
  { const pgr_egg_preview::Config on = parse("E1|1", 4), off = parse("E1|0", 4);
    assert(on.valid && on.enabled && off.valid && !off.enabled);
    const char *const bads[] = {"", "E1|", "E1|2", "E2|1", "e1|1", "E1|10"};
    for (const char *bad : bads) { const pgr_egg_preview::Config c = parse(bad, uint32_t(std::strlen(bad))); assert(!c.valid && !c.enabled); }
    assert(!parse(nullptr, 4).valid); }
  std::printf("PASS egg preview model: golden hatch, %zu saved eggs, selection and level rules\n", fixtures().size());
  return 0;
}
