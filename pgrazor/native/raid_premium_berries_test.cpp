// Drive the real held-throw controller with the existing fake inventory.
// Only the raid classification is substituted here. The Auto Throw fixture
// checks the live interaction, owner, species and ball identity separately.
#include "auto_throw.h"
#include <cassert>
#define PGR_BERRY_DIRECT_TEST 1
#define main unused_berry_suite
#include "encounter_berries_test.cpp"
#undef main

static bool qualifying;
bool pgr_manual_raid_premium(void* interaction, void* ball, void* state, int item) {
    assert(interaction && ball && !state && item==5);
    return qualifying;
}

int main() {
    const uint64_t tid = gettid();
    g_api = static_cast<const pgr_berry_api_v1*>(pgrazor_encounter_berries_api(1));
    auto cfg = make_config();
    assert(g_api && g_api->install(&cfg)==PGR_BERRY_OK);
    g_api->tick(tid,0);
    Obj bag{&c_bag}, ball{&c_pokeball};
    Ui ui{&c_ui,7};
    Scope scope{&c_scope,&bag,&ui};
    const int32_t ids[]={701,703,705};
    g_ball_type=5;
    auto check=[&](bool raid, int golden, int razz, int expected) {
        qualifying=raid;
        g_stock[706]=golden;g_stock[701]=razz;g_stock[705]=1;
        g_api->observe_enter(&scope,tid);
        arm(ids,3,tid);
        const int before=g_direct_calls;
        assert(g_api->submit(&ball,5,0,nullptr,tid)==PGR_BERRY_HOLD);
        g_api->tick(tid,0);
        assert(g_direct_calls==before+1 && g_cb_pool.berry==expected);
        g_api->observe_exit(&scope,tid);
    };
    check(true,1,1,706);
    check(true,0,1,701);
    check(true,0,0,705);
    check(false,1,0,705);
    qualifying=true;
    g_api->observe_enter(&scope,tid);
    g_api->update(nullptr,0,0,tid);
    assert(g_api->submit(&ball,5,0,nullptr,tid)==PGR_BERRY_PASS);
    g_api->observe_exit(&scope,tid);
    assert(g_live_roots==0);
    std::puts("PASS premium raid berries, all three fallback slots, encounter change and disarm");
}
