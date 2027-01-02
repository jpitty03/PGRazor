// Keep raid / research / Max Battle: run the ACTUAL facts reader and the ACTUAL transfer policy on a fake
// Pokemon with an origin detail. The setters are not exported by the core, so both sources are compiled in.
#include "transfer_facts.cpp"
#include "transfer_policy.cpp"
#include "pgrazor_native_api.h"

#include <cassert>
#include <cstdio>
#include <dlfcn.h>
#include <functional>
#include <map>
#include <thread>

// The fake managed-runtime scaffold; its baseline main is renamed and never called.
namespace fixture {
#define main transfer_facts_baseline_main_unused
#include "transfer_facts_test.cpp"
#undef main
}

extern "C" int pgr_form_is_costume(void *, int32_t, int32_t) { return 0; }

namespace {
// PokemonCreateDetail oneof values; the core reads them from the game by name.
constexpr int32_t kNone = 0, kWild = 1, kRaid = 3, kQuest = 4, kVsSeeker = 5, kStation = 10, kMaxBattle = 13;
struct FakeOrigin { void *klass; int32_t which; };
int f_origin, f_case, cls_origin;
FakeOrigin *g_origin = nullptr;

void field_get(void *obj, void *field, void *out) {
  if (field == &f_origin) { *static_cast<void **>(out) = g_origin; return; }
  if (field == &f_case) { assert(obj == g_origin); *static_cast<int32_t *>(out) = g_origin->which; return; }
  fixture::fake_field_get(obj, field, out);
}

int decision(const PgrTransferFactsApi *facts, uint32_t protect, FakeOrigin *origin) {
  g_origin = origin;
  fixture::reset_flags();
  fixture::g_size_val = 12;
  auto display = fixture::make_display();
  auto pk = fixture::make_pokemon(&display);
  const auto req = fixture::make_request(&pk, protect);
  PgrTransferFactsOut out{};
  assert(facts->inspect(&req, &out) == PGR_TF_VALID && fixture::g_handles.empty());
  PgrTransferInput v{};
  v.version = 1; v.size = sizeof(v);
  v.attack = out.attack; v.defense = out.defense; v.stamina = out.stamina; v.species = out.species;
  v.protect = protect; v.known = out.known; v.flags = out.flags;
  return static_cast<const PgrTransferApi *>(pgrazor_transfer_policy_api(1))->decide(&v);
}
}  // namespace

int main() {
  const auto *facts = static_cast<const PgrTransferFactsApi *>(pgrazor_transfer_facts_api(1));
  assert(facts);
  auto cfg = fixture::make_config();
  cfg.field_get_value = reinterpret_cast<void *>(&field_get);
  assert(facts->install(&cfg) == PGR_TF_OK);

  constexpr uint32_t raid = 2048, research = 4096, max_battle = 8192, gbl = 32768;
  FakeOrigin origin{&cls_origin, kMaxBattle};
  // Before the game metadata is resolved the origin is unknown: keep.
  for (uint32_t protect : {raid, research, max_battle, gbl}) assert(decision(facts, protect, &origin) == 6);
  assert(decision(facts, 0, &origin) == 0);

  pgr_transfer_facts_set_raid(&f_origin, &f_case, kRaid);
  pgr_transfer_facts_set_research(&f_origin, &f_case, kQuest);
  // A game without BreadBattleDetail or VsSeekerDetail: only those rules stay unknown.
  assert(decision(facts, max_battle, &origin) == 6);
  assert(decision(facts, gbl, &origin) == 6);
  assert(decision(facts, raid | research, &origin) == 0);

  pgr_transfer_facts_set_max_battle(&f_origin, &f_case, kMaxBattle);
  pgr_transfer_facts_set_gbl(&f_origin, &f_case, kVsSeeker);
  for (int32_t which : {kWild, kRaid, kQuest, kVsSeeker, kStation, kMaxBattle}) {
    origin.which = which;
    assert(decision(facts, 0, &origin) == 0);
    assert(decision(facts, raid, &origin) == (which == kRaid ? 24 : 0));
    assert(decision(facts, research, &origin) == (which == kQuest ? 25 : 0));
    assert(decision(facts, max_battle, &origin) == (which == kMaxBattle ? 27 : 0));
    assert(decision(facts, gbl, &origin) == (which == kVsSeeker ? 29 : 0));
  }
  // The game sent no origin for this Pokemon, or one without a case: not a confirmed ordinary catch, so keep.
  origin.which = kNone;
  for (FakeOrigin *missing : {static_cast<FakeOrigin *>(nullptr), &origin}) {
    assert(decision(facts, max_battle, missing) == 6);
    assert(decision(facts, gbl, missing) == 6);
    assert(decision(facts, 0, missing) == 0);
  }
  std::puts("PASS transfer origin facts: raid, research, Max Battle and GBL reward catches are told apart; an unresolved or missing origin keeps");
}
