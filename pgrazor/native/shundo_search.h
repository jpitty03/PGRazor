#pragma once
#include <cstdint>
#include <cstdio>

namespace shundo_search {
constexpr uint64_t find_ms = 75000;

// An older Java client only sent perfect-IV spots and omitted the last field.
inline bool parse_spot(const char *s, unsigned long long &request, int &dex, double &lat, double &lon,
                       int &go, int &running, int &keep, int &bg, int &floor) {
    char tail = 0;
    if (std::sscanf(s, "S2|%llu|%d|%lf|%lf|%d|%d|%d|%d|%d%c",
                    &request, &dex, &lat, &lon, &go, &running, &keep, &bg, &floor, &tail) == 9)
        return floor >= 0 && floor <= 100;
    floor = 100;
    return std::sscanf(s, "S2|%llu|%d|%lf|%lf|%d|%d|%d|%d%c",
                       &request, &dex, &lat, &lon, &go, &running, &keep, &bg, &tail) == 8;
}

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
