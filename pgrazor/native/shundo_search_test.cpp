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
    BerryOrder order;
    int bag[709]{};
    auto stock = [&](int id) { assert(berry_priority::valid(id)); return bag[id]; };
    auto item = [](const char *name) {
        if (!std::strcmp(name, "GoldenRazzBerry")) return 706;
        assert(!std::strcmp(name, "RazzBerry"));
        return 701;
    };
    char original[] = "S1|7|98765|1|1|-1|0";
    assert(!extract_transfer(original));
    char optedIn[] = "S1|7|98765|1|1|-1|0|T=1";
    assert(extract_transfer(optedIn) && !std::strcmp(optedIn, original));
    char withBerries[] = "S2|7|25|48|2|1|1|80|0|80|B=705,708|T=1";
    assert(extract_transfer(withBerries) && order.extract(withBerries) && order.count == 2 && spot(withBerries));
    char invalid[] = "S2|7|25|48|2|1|1|80|0|80|T=11";
    char repeated[] = "S2|7|25|48|2|1|1|80|0|80|T=1|T=1";
    assert(!extract_transfer(invalid) && !spot(invalid));
    assert(!extract_transfer(repeated) && !spot(repeated));
    int enabled = 1, keepAll = 0, unreadable = 0;
    auto read = [&](int slot, int *out) {
        assert(slot == 5 || slot == 35);
        if (slot == unreadable) return -1;
        *out = slot == 5 ? enabled : keepAll;
        return 0;
    };
    assert(!transfer_allowed(false, read) && transfer_allowed(true, read));
    enabled = 0;
    assert(!transfer_allowed(true, read));
    enabled = keepAll = 1;
    assert(!transfer_allowed(true, read));
    keepAll = 0; unreadable = 35;
    assert(!transfer_allowed(true, read));
    unreadable = 5;
    assert(!transfer_allowed(true, read));
    TransferWait wait{100, 100};
    int calls = 0;
    auto submit = [&]() { return ++calls == 1 ? 0 : 1; };
    assert(wait.poll(100, true, submit) == TransferWait::Waiting);
    assert(wait.poll(349, true, submit) == TransferWait::Waiting && calls == 1);
    assert(wait.poll(350, true, submit) == TransferWait::Submitted && calls == 2);
    wait = {100, 100};
    assert(wait.poll(100, true, [] { return 0; }) == TransferWait::Waiting);
    assert(wait.poll(350, false, submit) == TransferWait::Kept && calls == 2);
    wait = {100, 100};
    assert(wait.poll(15100, true, submit) == TransferWait::Unavailable && calls == 2);
    wait = {100, 100};
    assert(wait.poll(101, true, [] { return -1; }) == TransferWait::Unavailable);
    std::puts("PASS Shiny Sniper transfer opt-in, berries, Keep All, master switch, missing settings, delayed storage, cancellation and timeout");
    assert(order.extract(original) && !order.count);
    assert(!order.choose(stock, item));
    bag[701] = 1;
    assert(order.choose(stock, item) == 701);
    bag[706] = 10;
    assert(order.choose(stock, item) == 706);
    char skipId[] = "S1|7|98765|1|1|-1|0|B=none";
    assert(order.extract(skipId) && !std::strcmp(skipId, original));
    assert(!order.choose(stock, item) && !order.choose(stock, item)); // Initial throw and retry, both berries stocked.
    char skipSpot[] = "S2|7|25|48|2|1|1|80|0|80|B=none|T=1";
    assert(extract_transfer(skipSpot) && order.extract(skipSpot) && spot(skipSpot));
    assert(!order.choose(stock, item));
    assert(order.extract(original) && order.choose(stock, item) == 706);
    char byId[] = "S1|7|98765|1|1|-1|0|B=705";
    assert(order.extract(byId) && !std::strcmp(byId, original));
    assert(!order.choose(stock, item)); // No unselected Golden Razz or Razz when out of Pinaps.
    bag[705] = 1;
    assert(order.choose(stock, item) == 705);
    char bySpot[] = "S2|7|25|48|2|1|1|80|0|80|B=705,708,703";
    assert(order.extract(bySpot) && spot(bySpot) && keep == 80 && floor == 80);
    bag[708] = bag[703] = 1;
    assert(order.choose(stock, item) == 705);
    bag[705] = 0;
    assert(order.choose(stock, item) == 708);
    bag[708] = 0;
    assert(order.choose(stock, item) == 703);
    bag[703] = 0;
    assert(!order.choose(stock, item));
    assert(order.extract(original) && order.choose(stock, item) == 706);
    const char *bad[] = {"", "0", "none,701", "701,none", "none|B=705", "707", "705,705", "705,708,703,701", "705,", "705, 701", "705|B=706", "705x", "000705"};
    for (auto value : bad) {
        char cfg[80];
        std::snprintf(cfg, sizeof(cfg), "%s|B=%s", original, value);
        assert(!order.extract(cfg));
    }
    std::puts("PASS Shiny Sniper berry override: default, none, ID and spot targets, stock changes, strict priority and invalid lists");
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
    assert(!r.record(false, false, true));
    assert(!r.record(false, false)); // timeout
    assert(!r.record(false, false, true));
    assert(!r.record(false, true)); // different reply
    assert(!r.record(false, false, true));
    assert(r.record(false, false, true));
    assert(r.completed == 2 && !r.closed);
    for (int i = 0; i < 4; ++i) assert(!r.record(true, false, true));
}
