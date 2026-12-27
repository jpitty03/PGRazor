#include "shundo_search.h"
#undef NDEBUG
#include <cassert>

int main() {
    using namespace shundo_search;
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
