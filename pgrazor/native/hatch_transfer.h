#pragma once
#include <cstddef>
#include <cstdint>
#include <unordered_set>
#include <vector>

struct PgrSharedMetadataOutput;
struct PgrTransferExecEvent;

// Auto-transfer for hatched Pokemon. While auto-transfer is on, the Pokemon storage is read every few
// seconds on the map; the first read records every hatched Pokemon already there (never transferred).
// A hatched Pokemon that appears later goes through the same rules as a catch (protections, keep list,
// IV / level / PvP keeps, Keep all, evolve-before-transfer) and is released through the shared transfer
// broker, one at a time. Switching accounts, disabling auto-transfer or enabling Keep hatched
// Pokémon clears the record and queue. The next scan starts fresh. Unity owner thread only.
void pgr_hatch_transfer_tick(uint64_t tid, const PgrSharedMetadataOutput *metadata);
void pgr_hatch_transfer_stop(uint64_t tid);
// Claims a broker event for a hatch release (called from the shared host's transfer drain).
bool pgr_hatch_transfer_event(const PgrTransferExecEvent *event);

namespace pgr_hatch_transfer {

// Tells new hatches from those already in storage. The first observe() only records; each later one
// returns the hatched ids not recorded before, in storage order, and records them.
class Tracker {
 public:
  template <class Visit>
  std::vector<uint64_t> observe(const Visit &for_each_hatched) {
    std::vector<uint64_t> fresh;
    for_each_hatched([&](uint64_t id) {
      if (!id || known_.count(id)) return;
      if (baseline_ && fresh.size() >= kBatchLimit) return;  // left for the next read
      known_.insert(id);
      if (baseline_) fresh.push_back(id);
    });
    baseline_ = true;
    return fresh;
  }
  void reset() { known_.clear(); baseline_ = false; }
  bool has_baseline() const { return baseline_; }
  static constexpr size_t kBatchLimit = 64;

 private:
  std::unordered_set<uint64_t> known_;
  bool baseline_ = false;
};

}  // namespace pgr_hatch_transfer
