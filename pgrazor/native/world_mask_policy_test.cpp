#include "world_mask_policy.h"
#undef NDEBUG
#include <cassert>
#include <cstdio>
#include <set>

// Cameras are plain objects here; a root is the camera's address and `roots` proves each is freed once.
struct Camera {int mask;bool alive=true;};
static std::set<uintptr_t> roots;
static WorldMasks masks;
static bool on(Camera &c){
    return masks.hide(&c, c.mask,
        [](void *p) { const auto r = reinterpret_cast<uintptr_t>(p); assert(roots.insert(r).second); return r; },
        [&](int v) { c.mask = v; });
}
static Camera *failing = nullptr;  // this camera's setter throws
static WorldMasks::Shown show(){
    return masks.show(
        [](uintptr_t r, int mask) {
            assert(roots.count(r));
            auto *c = reinterpret_cast<Camera *>(r);
            if (c == failing) throw 1;
            if (c->alive) c->mask = mask;
        },
        [](uintptr_t r) { assert(roots.erase(r) == 1); });
}
static bool off(){ const auto s = show(); assert(!s.failed); return s.restored; }

int main() {
    constexpr int kWorldMap = 1 << 13, kMap = 0x7fffff5f, kOther = 0x0000a117;

    // Plain on and off, twice; off with nothing held does nothing.
    Camera map{kMap};
    for (int i = 0; i < 2; ++i) {
        assert(on(map) && map.mask == 0 && !on(map) && masks.held());
        assert(off() && map.mask == kMap && !masks.held() && roots.empty() && !off());
    }

    // A menu opens and closes while hidden: the game clears, then sets, the WorldMap layer on our 0.
    // The whole mask must come back, not that one layer.
    on(map);
    map.mask &= ~kWorldMap; assert(!on(map));
    map.mask |= kWorldMap; assert(on(map) && map.mask == 0);
    off();
    assert(map.mask == kMap);

    // Switched on while a menu had the map layer out: the layer added later is kept too.
    map.mask = kMap & ~kWorldMap;
    on(map); map.mask |= kWorldMap; on(map); off();
    assert(map.mask == kMap);

    // Another scene's main camera is hidden meanwhile: each gets its own mask back.
    Camera other{kOther};
    on(map); on(other); on(map); off();
    assert(map.mask == kMap && other.mask == kOther && roots.empty());

    // Destroyed cameras are let go, by a prune or when switched off, and are not written to.
    on(map); on(other); other.alive = false;
    masks.prune([](uintptr_t r) { if (reinterpret_cast<Camera *>(r)->alive) return false; roots.erase(r); return true; });
    assert(roots.size() == 1); map.alive = false; off();
    assert(map.mask == 0 && other.mask == 0 && roots.empty());

    // One camera's restore fails once: the other two still come back, and the next pass restores it with
    // its whole mask. Each camera is tried as the failing one, since the order is not fixed.
    Camera three[3] = {{kMap}, {kOther}, {kWorldMap}};
    const int want[3] = {kMap, kOther, kWorldMap};
    for (int f = 0; f < 3; ++f) {
        for (Camera &c : three) assert(on(c));
        failing = &three[f];
        const auto first = show();
        assert(first.restored == 2 && first.failed == 1 && masks.held() && roots.size() == 1);
        for (int i = 0; i < 3; ++i) assert(three[i].mask == (i == f ? 0 : want[i]));
        failing = nullptr;
        const auto second = show();
        assert(second.restored == 1 && !second.failed && three[f].mask == want[f] && !masks.held() && roots.empty());
    }

    // Switched on again after a failed restore: the kept mask survives and comes back later.
    on(three[0]); failing = &three[0]; show(); failing = nullptr;
    three[0].mask |= kWorldMap; assert(on(three[0]) && off());
    assert(three[0].mask == kMap && roots.empty());
    std::puts("world_mask_policy_test: ok");
}
