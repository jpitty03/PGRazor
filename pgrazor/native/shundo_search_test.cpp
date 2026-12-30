#include "shundo_search.h"
#undef NDEBUG
#include <cassert>

int main() {
    using namespace shundo_search;
    unsigned long long request;
    int dex, go, running, keep, bg, floor;
    double lat, lon;
    auto spot = [&](const char *s) { return parse_spot(s, request, dex, lat, lon, go, running, keep, bg, floor); };
    assert(spot("S2|7|25|48.5|2.5|0|1|-1|1|90") && floor == 90);
    assert(request == 7 && dex == 25 && lat == 48.5 && lon == 2.5 && !go && running && keep == -1 && bg == 1);
    assert(spot("S2|7|25|48|2|1|1|80|0|0") && floor == 0);
    assert(spot("S2|7|25|48|2|1|1|80|0") && floor == 100);
    assert(spot("S2|7|25|48|2|1|1|-1|0|100") && floor == 100);
    assert(!spot("S2|7|25|48|2|1|1|-1|0|101"));
    assert(!spot("S2|7|25|48|2|1|1|-1|0|-1"));
    assert(!spot("S2|7|25|48|2|1|1|-1|0|"));
    assert(!spot("S2|7|25|48|2|1|1|-1|0|80x"));
    static_assert(find_ms == 75000, "Keep full map fallback for unknown spawns");
    assert(!waited_for_target(false, 0, 42000));
    assert(!waited_for_target(false, 32000, 33999));
    assert(waited_for_target(false, 32000, 34000));
    assert(!waited_for_target(true, 32000, 41999));
    assert(waited_for_target(true, 32000, 42000));
    Replies r;
    assert(!r.record(false, true));
    assert(!r.record(false, true));
    assert(!r.record(false, false)); // success, another status, or a missing response
    assert(!r.record(false, true));
    assert(!r.record(false, true));
    assert(r.record(false, true));
    r = {};
    assert(!r.record(false, true));
    for (int i = 0; i < 5; ++i) assert(!r.record(true, true));
}
