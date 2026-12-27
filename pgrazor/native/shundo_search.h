#pragma once
#include <cstdint>

namespace shundo_search {
constexpr uint64_t find_ms = 75000;

// ID-less spots rely entirely on the map and can require a second batch.
inline bool waited_for_target(bool spot, uint64_t fresh_at, uint64_t now) {
    return fresh_at && now >= fresh_at && now - fresh_at >= (spot ? 10000u : 2000u);
}

// Only explicit, consecutive "closed" responses count. A transport error
// tells us nothing about the spawn, so a timeout breaks the streak too.
struct Replies {
    unsigned closed = 0;
    bool record(bool spot, bool is_closed) {
        closed = !spot && is_closed ? closed + 1 : 0;
        return closed >= 3;
    }
};
}
