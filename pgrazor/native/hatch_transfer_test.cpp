#include "hatch_transfer.h"
#include <cstdio>
#include <vector>

using pgr_hatch_transfer::Tracker;

static int failures = 0;
#define CHECK(c) do { if (!(c)) { std::printf("FAIL line %d: %s\n", __LINE__, #c); ++failures; } } while (0)

static std::vector<uint64_t> run(Tracker &t, const std::vector<uint64_t> &storage) {
  return t.observe([&](auto visit) { for (uint64_t id : storage) visit(id); });
}

int main() {
  Tracker t;
  // First read only records what is already there.
  CHECK(run(t, {1, 2, 3}).empty());
  CHECK(t.has_baseline());
  // Same storage: nothing new.
  CHECK(run(t, {1, 2, 3}).empty());
  // A new hatch is returned once.
  auto fresh = run(t, {1, 2, 3, 9});
  CHECK(fresh.size() == 1 && fresh[0] == 9);
  CHECK(run(t, {1, 2, 3, 9}).empty());
  // A transferred one disappearing and a zero id are ignored.
  CHECK(run(t, {1, 0, 3}).empty());
  // Protection enabled, then disabled after 50 hatched: never catch up on 50.
  t.reset();
  CHECK(run(t, {1, 2, 3, 50}).empty());
  CHECK(run(t, {1, 2, 3, 50, 51}) == std::vector<uint64_t>{51});
  // More than the batch limit: the rest come on the next read, none are lost.
  std::vector<uint64_t> many = {1, 2, 3, 50};
  for (uint64_t i = 0; i < Tracker::kBatchLimit + 5; ++i) many.push_back(1000 + i);
  CHECK(run(t, many).size() == Tracker::kBatchLimit);
  CHECK(run(t, many).size() == 5);
  CHECK(run(t, many).empty());
  if (failures) return 1;
  std::printf("hatch transfer: PASS (baseline, new hatches once, reset, batch carry-over)\n");
  return 0;
}
