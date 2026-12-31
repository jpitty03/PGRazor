#pragma once
#include "berry_priority.h"
#include <cstdint>
#include <cstdio>
#include <cstring>

namespace shundo_search {
constexpr uint64_t find_ms = 75000;

struct BerryOrder {
    int32_t ids[3]{};
    uint32_t count = 0;

    // Strip the optional suffix before the existing S1 or S2 parser runs.
    // No suffix retains the original order, even with an older client.
    bool extract(char *config) {
        count = 0;
        char *suffix = std::strstr(config, "|B=");
        if (!suffix) return true;
        if (!suffix[3] || !berry_priority::parse(suffix + 3, ids, count)) return false;
        *suffix = '\0';
        return true;
    }

    template<class Stock, class ItemId>
    int choose(Stock stock, ItemId item_id) const {
        if (!count) {
            int golden = item_id("GoldenRazzBerry");
            if (stock(golden)) return golden;
            int razz = item_id("RazzBerry");
            return stock(razz) ? razz : 0;
        }
        for (uint32_t i = 0; i < count; ++i) if (stock(ids[i])) return ids[i];
        return 0; // A custom list never spends a different berry.
    }
};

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

// A timeout or a different reply breaks each streak. An already completed
// encounter can be reported when Autopilot caught a spawn before it was selected.
struct Replies {
    unsigned closed = 0, completed = 0;
    bool record(bool spot, bool is_closed, bool already = false) {
        closed = !spot && is_closed ? closed + 1 : 0;
        completed = !spot && already ? completed + 1 : 0;
        return closed >= 3 || completed >= 2;
    }
};
}
